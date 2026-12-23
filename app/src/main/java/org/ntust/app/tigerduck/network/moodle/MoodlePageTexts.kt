package org.ntust.app.tigerduck.network.moodle

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import org.ntust.app.tigerduck.network.model.moodle.MoodleCourseMaterials
import org.ntust.app.tigerduck.network.model.moodle.MoodleFile
import org.ntust.app.tigerduck.network.model.moodle.MoodlePageMedia
import org.ntust.app.tigerduck.network.model.moodle.MoodlePageText
import org.ntust.app.tigerduck.shared.tls.pinHostName
import java.net.URI
import java.security.MessageDigest

/** A section's number and name as Moodle sent them, which a report version names a copy by. */
data class MoodleSectionPlace(val number: Int, val name: String)

/**
 * Course page text, a label's or a section summary's, as the Materials page keeps it: scrubbed of
 * Moodle's credentials, with its text, its media and its report version. Ported from iOS
 * `MoodlePageText.decoded` and `MoodleCourseMaterials.withoutPageText`.
 */
object MoodlePageTexts {

    /**
     * [raw] scrubbed, or null when it shows neither text nor media. [place] is the section's raw
     * number and name; a copy outside one, not [visible] or not [reportable] gets no report version.
     */
    fun decoded(raw: String, place: MoodleSectionPlace?, visible: Boolean, reportable: Boolean): MoodlePageText? {
        if (raw.isBlank()) return null
        val html = MoodleCredentialScrub.strippedHtml(raw) ?: return null
        val body = runCatching { Jsoup.parseBodyFragment(html).body() }.getOrNull() ?: return null
        val text = MoodleHtmlText.plainText(html)
        val media = body.select("img[src], video, audio, iframe, object, embed").mapNotNull(::media).distinct()
        if (text.isEmpty() && media.isEmpty()) return null
        val rich = body.select("a[href], img, iframe, video, audio, object, embed, table").isNotEmpty()
        val version = place?.takeIf { reportable && visible }?.let { reportVersion(raw, it, visible) }
        return MoodlePageText(html, text, rich, media, version)
    }

    /** What the backend stores too: visible, visible to this user and without access restrictions. */
    fun isReportable(visible: Int?, userVisible: Boolean?, availability: String?): Boolean =
        visible == 1 && userVisible == true && availability.isNullOrBlank()

    private fun media(element: Element): MoodlePageMedia? = when (val tag = element.tagName().lowercase()) {
        "img" -> MoodlePageMedia.IMAGE
        "video" -> MoodlePageMedia.VIDEO
        // A link to its file on the page, as other embeds are, when it has a source to link.
        "audio" -> MoodlePageMedia.AUDIO.takeIf { element.attr("src").isNotBlank() || element.selectFirst("source[src]") != null }
        "iframe", "object", "embed" -> {
            val source = element.attr(if (tag == "object") "data" else "src").trim()
            val host = sourceHost(source)?.let(::pinHostName)
            val video = host != null && VIDEO_HOSTS.any { host == it || host.endsWith(".$it") }
            if (video) MoodlePageMedia.VIDEO else MoodlePageMedia.WEBSITE
        }
        else -> null
    }

    private fun sourceHost(source: String): String? =
        runCatching { URI(source).host }.getOrNull() ?: source.toHttpUrlOrNull()?.host

    private val VIDEO_HOSTS = listOf("youtube.com", "youtube-nocookie.com", "youtu.be", "vimeo.com")

    /**
     * The lowercase hex SHA-256 of the section number, the section name, the visible flag and the
     * HTML, joined by U+001F after [MoodleCredentialScrub.strippedText], which the backend computes
     * alike (`MoodlePageTextVersions.json`).
     */
    fun reportVersion(html: String, place: MoodleSectionPlace, visible: Boolean): String {
        val fields = listOf(
            place.number.toString(),
            MoodleCredentialScrub.strippedText(place.name),
            if (visible) "1" else "0",
            MoodleCredentialScrub.strippedText(html).replace("\r\n", "\n"),
        )
        val digest = MessageDigest.getInstance("SHA-256").digest(fields.joinToString("\u001F").toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    /**
     * [materials] as the device may keep them: as they are, or, when their page text could not be
     * checked against the access key ([MoodleCourseMaterials.pageTextUnchecked]), without any, a
     * section left with nothing gone. Null for those that stay in memory ([MoodleCourseMaterials.staysInMemory]).
     */
    fun cacheable(materials: MoodleCourseMaterials): MoodleCourseMaterials? {
        if (materials.staysInMemory) return null
        // The same value when nothing is left out, which the feed keeps with its time (MoodleFeed.keep).
        val holdsPageText = materials.sections.any { section -> section.summary != null || section.materials.any { it.isLabel } }
        if (!materials.pageTextUnchecked || !holdsPageText) return materials
        val sections = materials.sections.mapNotNull { section ->
            val kept = section.materials.filterNot { it.isLabel }
            if (kept.isEmpty()) null else section.copy(materials = kept, summary = null)
        }
        return materials.copy(sections = sections, pageTextUnchecked = false)
    }

    /**
     * Whether [value] holds one of [secrets] in any case, as written or with its HTML entities and
     * percent escapes decoded, a few times over, a malformed escape kept as it is.
     */
    internal fun holdsAny(value: String, secrets: List<String>): Boolean =
        forms(value).any { form -> secrets.any { form.contains(it, ignoreCase = true) } }

    /** [value] as written, then with one more layer of encoding taken off each time. */
    private fun forms(value: String): Sequence<String> = generateSequence(value) { form ->
        MoodleCredentialScrub.lenientPercentDecoded(Parser.unescapeEntities(form, false)).takeIf { it != form }
    }.take(MAX_DECODES + 1)

    /** How many layers of encoding [holdsAny] takes off. */
    private const val MAX_DECODES = 4

    /**
     * [listed] checked for [token] and the keys [infos] name ([withoutCredentials]). A site that
     * names no key leaves page text unchecked; one whose key the app cannot use, all of it in memory.
     */
    fun checked(listed: MoodleCourseMaterials, token: String, infos: List<MoodleSiteInfo>): MoodleCourseMaterials =
        withoutCredentials(listed, listOf(token) + infos.flatMap { it.keys }).copy(
            pageTextUnchecked = infos.any { it.keys.isEmpty() },
            staysInMemory = infos.any { it.unusableKey != null },
        )

    /**
     * The scrub removes the credential forms it knows; this compares the values themselves. A label,
     * summary, link or file address that still holds one of [credentials] ([holdsAny]) is left out, a
     * folder or section left with nothing goes, and any other name, a file's or a listed section's
     * included, loses it, by the same check.
     */
    fun withoutCredentials(materials: MoodleCourseMaterials, credentials: List<String?>): MoodleCourseMaterials {
        val secrets = credentials.filterNotNull().filter { it.isNotEmpty() }
        if (secrets.isEmpty()) return materials
        fun holds(value: String): Boolean = holdsAny(value, secrets)
        // A name loses each value as written; one still holding a value in another form ([holdsAny])
        // loses it from its decoded form, or goes blank.
        fun masked(name: String): String {
            if (!holds(name)) return name
            return listOf(name, forms(name).last()).map { without(it, secrets) }.firstOrNull { !holds(it) }.orEmpty()
        }
        fun safe(file: MoodleFile) = file.takeUnless { holds(it.url) }?.renamed(masked(file.name), file.path?.let(::masked))
        fun safe(text: MoodlePageText?) = text?.takeUnless { holds(it.html) || holds(it.text) }
        val sections = materials.sections.mapNotNull { section ->
            val kept = section.materials.mapNotNull { material ->
                val files = material.files.mapNotNull(::safe)
                when {
                    material.isLabel -> material.takeIf { safe(it.text) != null && !holds(it.name) }
                    material.link?.let(::holds) == true || files.isEmpty() && material.files.isNotEmpty() -> null
                    else -> material.copy(name = masked(material.name), files = files)
                }
            }
            val summary = safe(section.summary)
            if (kept.isEmpty() && summary == null) return@mapNotNull null
            section.copy(name = masked(section.name), materials = kept, summary = summary)
        }
        return materials.copy(
            sections = sections,
            sectionNames = materials.sectionNames?.map { it.copy(name = masked(it.name)) },
        )
    }

    /** [name] with every one of [secrets] gone, one its own removal puts together too. */
    private fun without(name: String, secrets: List<String>): String {
        var kept = name
        while (true) {
            val secret = secrets.firstOrNull { kept.contains(it, ignoreCase = true) } ?: return kept
            kept = kept.replace(secret, "", ignoreCase = true)
        }
    }
}
