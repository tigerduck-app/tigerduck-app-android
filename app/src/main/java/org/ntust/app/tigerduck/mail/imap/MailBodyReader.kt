package org.ntust.app.tigerduck.mail.imap

import jakarta.mail.Part
import jakarta.mail.internet.MimePart
import java.util.Locale
import org.ntust.app.tigerduck.mail.InlinePictures
import org.ntust.app.tigerduck.mail.MailError
import org.ntust.app.tigerduck.mail.MailErrors
import org.ntust.app.tigerduck.mail.MailLimits
import org.ntust.app.tigerduck.mail.imap.AngusMailSession.PartKind
import org.ntust.app.tigerduck.mail.mime.MailCharsets
import org.ntust.app.tigerduck.mail.mime.MimeWalker
import org.ntust.app.tigerduck.mail.mime.TextCleaning
import org.ntust.app.tigerduck.mail.model.InlineImage
import org.ntust.app.tigerduck.mail.model.MailAttachment
import org.ntust.app.tigerduck.mail.model.MailBody
import org.ntust.app.tigerduck.shared.RequestStop
import java.io.ByteArrayOutputStream

/**
 * Reads a mail into a [MailBody]: its text, the images its HTML names, and every other part as an
 * attachment. [MailLimits] bounds each part and all of them together, by what the parts hold as
 * they are read, whatever they said they hold; what does not fit is an attachment, so no part is
 * left out without a word.
 */
internal object MailBodyReader {
    /** [parts] of [mail], whose folder is open under [uidValidity]: one that will not parse says it ([MailError.Protocol]). */
    fun read(mail: Part, uidValidity: Long): MailBody = try {
        parts(mail)
    } catch (e: Exception) {
        val error = MailErrors.classify(e)
        throw if (error is MailError.Protocol) MailError.Protocol(error.message.orEmpty(), error, uidValidity) else error
    }

    private fun parts(mail: Part): MailBody {
        val leaves = MimeWalker.leaves(mail).map { it to AngusMailSession.kindOf(it.part) }
        val html = mutableListOf<String>()
        val plain = mutableListOf<String>()
        val whole = mutableSetOf<String>() // the leaves shown whole in the page or the text
        var textLeft = MailLimits.TEXT_TOTAL_BYTES
        for ((leaf, kind) in leaves) {
            if (kind !is PartKind.Text || textLeft == 0) continue
            val (bytes, more) = readAtMost(leaf.part, minOf(textLeft, MailLimits.TEXT_PART_BYTES))
            textLeft -= bytes.size
            (if (kind.html) html else plain) += MailCharsets.decode(bytes, AngusMailSession.charsetOf(leaf.part))
            if (!more) whole += leaf.path
        }
        val page = html.joinToString("\n")
        val named = InlinePictures.named(page, leaves.mapNotNull { (_, kind) -> (kind as? PartKind.Inline)?.contentId })
        val inline = LinkedHashMap<String, InlineImage>()
        var imagesLeft = MailLimits.INLINE_TOTAL_BYTES
        for ((leaf, kind) in leaves) {
            if (kind !is PartKind.Inline || kind.contentId !in named || kind.contentId in inline || leastBytes(leaf.part) > imagesLeft) continue
            val (bytes, more) = readAtMost(leaf.part, minOf(imagesLeft, MailLimits.INLINE_IMAGE_BYTES).toInt())
            if (more) continue
            imagesLeft -= bytes.size
            inline[kind.contentId] = InlineImage(AngusMailSession.baseType(leaf.part), bytes, leaf.path, fileName(leaf.part))
            whole += leaf.path
        }
        return MailBody(
            html = page.ifEmpty { null },
            plain = plain.joinToString("\n\n").ifEmpty { null },
            attachments = leaves.filter { (leaf, _) -> leaf.path !in whole }.map { (leaf, _) -> attachment(leaf) },
            inlineImages = inline,
        )
    }

    /** Whether a list shows a mail of these [parts] as having attachments: an image meant for a page is one where there is no page. */
    fun hasAttachments(parts: List<PartKind>): Boolean =
        PartKind.Attachment in parts || (PartKind.Text(html = true) !in parts && parts.any { it is PartKind.Inline })

    /**
     * The least [part] holds once decoded: its size is counted as it was sent. Base64 is 57 bytes to
     * a line of 78, and a little less with shorter lines; quoted-printable can take three for one.
     */
    private fun leastBytes(part: Part): Long {
        val sent = part.size.toLong()
        return when (runCatching { (part as? MimePart)?.encoding }.getOrNull()?.trim()?.lowercase(Locale.ROOT)) {
            "base64" -> sent * 18 / 25
            "quoted-printable" -> sent / 3
            else -> sent
        }
    }

    /** At most [limit] bytes of [part], and whether it holds more. Each is a FETCH, so a stop is asked about first. */
    private fun readAtMost(part: Part, limit: Int): Pair<ByteArray, Boolean> {
        RequestStop.check()
        val out = ByteArrayOutputStream()
        val more = part.inputStream.use { AngusMailSession.copyBounded(it, out, limit.toLong()) }
        return out.toByteArray() to more
    }

    private fun attachment(leaf: MimeWalker.Leaf) = MailAttachment(
        partId = leaf.path,
        fileName = fileName(leaf.part),
        contentType = AngusMailSession.baseType(leaf.part),
        sizeBytes = leaf.part.size.toLong().coerceAtLeast(0),
        contentId = MimeWalker.contentId(leaf.part),
    )

    private fun fileName(part: Part): String =
        TextCleaning.clean(runCatching { part.fileName }.getOrNull()).ifBlank { InlinePictures.unnamed(AngusMailSession.baseType(part)) }
}
