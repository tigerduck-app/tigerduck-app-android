package org.ntust.app.tigerduck.mail

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.ntust.app.tigerduck.files.RasterImage
import org.ntust.app.tigerduck.mail.mime.MimeWalker
import org.ntust.app.tigerduck.mail.model.InlineImage
import org.ntust.app.tigerduck.mail.model.MailAttachment
import org.ntust.app.tigerduck.mail.model.MailBody
import java.net.URLDecoder
import java.util.Locale

/**
 * Which of a mail's inline images its HTML draws, asked in one place by all that have to agree: the
 * reader, which fetches those alone, the page, and the list of attachments, which has every other.
 */
object InlinePictures {
    /** The types the page draws, as `data:` addresses. */
    val DRAWN_TYPES = setOf("image/png", "image/jpeg", "image/gif", "image/webp")

    /** An `<img>` of the page with a `cid:` address, and the key of the image drawn there; null for none. */
    class Place(val img: Element, val key: String?)

    /**
     * Every `cid:` place of [page], in order, with what of [images] goes there. Each place counts
     * its image against [MailLimits.INLINE_TOTAL_BYTES], as the page's HTML holds it once for each:
     * past that nothing is drawn.
     */
    fun places(page: Document, images: Map<String, InlineImage>): List<Place> {
        val index = ContentIds(images.keys)
        var left = MailLimits.INLINE_TOTAL_BYTES
        return cidImages(page).map { img ->
            val key = index.named(img.attr("src"))?.takeIf { key ->
                val image = images.getValue(key)
                image.contentType.lowercase(Locale.ROOT) in DRAWN_TYPES && image.bytes.size <= left
            }
            if (key != null) left -= images.getValue(key).bytes.size
            Place(img, key)
        }
    }

    /** Those of [contentIds] that [html], as sent, has an `<img>` for. */
    fun named(html: String, contentIds: Collection<String>): Set<String> {
        if (contentIds.isEmpty() || !mentionsCid(html)) return emptySet()
        val index = ContentIds(contentIds)
        return cidImages(Jsoup.parse(html)).mapNotNullTo(mutableSetOf()) { index.named(it.attr("src")) }
    }

    fun mentionsCid(html: String): Boolean = html.contains(SCHEME, ignoreCase = true)

    /** What a part is called when the sender gave it no name. */
    fun unnamed(contentType: String): String =
        RasterImage.entries.firstOrNull { it.mimeType == contentType.lowercase(Locale.ROOT) }?.let { MailFileNames.image(null, it) } ?: "attachment"

    private fun cidImages(page: Document) = page.select("img[src]").filter { it.attr("src").trim().startsWith(SCHEME, ignoreCase = true) }

    /**
     * Content-IDs as an address names them: percent-encoded or not, in angle brackets or not, and
     * in any case, though one that matches as written comes first.
     */
    private class ContentIds(ids: Collection<String>) {
        private val asWritten = ids.associateBy(::bare)
        private val anyCase = ids.associateBy { bare(it).lowercase(Locale.ROOT) }

        fun named(src: String): String? {
            val raw = src.trim().drop(SCHEME.length)
            val names = listOf(bare(raw), bare(decoded(raw)))
            return names.firstNotNullOfOrNull { asWritten[it] } ?: names.firstNotNullOfOrNull { anyCase[it.lowercase(Locale.ROOT)] }
        }

        private fun bare(id: String) = id.trim().removePrefix("<").removeSuffix(">")

        private fun decoded(s: String) = runCatching { URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)
    }

    private const val SCHEME = "cid:"
}

/** This mail with each inline image that [sanitizedHtml], its page, does not draw among its attachments; all of them with no page. */
fun MailBody.listingUndrawn(sanitizedHtml: String?): MailBody {
    if (inlineImages.isEmpty()) return this
    val drawn = sanitizedHtml?.let { html -> InlinePictures.places(Jsoup.parseBodyFragment(html), inlineImages).mapNotNull { it.key } }.orEmpty().toSet()
    return copy(attachments = attachments + pictures { it !in drawn })
}

/** Every file of the mail, the images its page draws too: what a forward or a reopened draft, whose text is plain, carries over. */
fun MailBody.everyFile(): List<MailAttachment> = attachments + pictures { true }

/** An image cached with no part ID is reached by its Content-ID ([MimeWalker.find]). Its size is the encoded one, as every attachment's. */
private fun MailBody.pictures(which: (String) -> Boolean): List<MailAttachment> = inlineImages.filterKeys(which).map { (cid, image) ->
    MailAttachment(
        partId = image.partId ?: (MimeWalker.CONTENT_ID_PATH + cid),
        fileName = image.fileName ?: InlinePictures.unnamed(image.contentType),
        contentType = image.contentType,
        sizeBytes = (image.bytes.size + 56L) / 57 * 78,
        contentId = cid,
    )
}
