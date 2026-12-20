package org.ntust.app.tigerduck.network.moodle

import org.jsoup.Jsoup
import org.jsoup.nodes.Comment
import org.jsoup.nodes.DataNode
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import org.ntust.app.tigerduck.shared.tls.pinHostName
import java.net.URI

/**
 * The places a Moodle credential rides in a URL: `token` and `wstoken` parameters, a
 * `/wstoken/<token>` segment, and the private access key in `/tokenpluginfile.php/<key>/`. Course
 * page text (labels and section summaries) goes through here before it is kept. Ported from iOS
 * `MoodleCredentialScrub`.
 */
object MoodleCredentialScrub {

    /**
     * A site [url] without its credentials and otherwise as written, the key's file under
     * `/pluginfile.php/`; another host's URL loses only its user information, which every URL
     * loses. A relative URL counts as the site's. Names and segments compare after
     * percent-decoding. One that does not parse is scrubbed as text ([strippedText]).
     */
    fun stripped(url: String): String {
        val uri = runCatching { URI(url) }.getOrNull() ?: return strippedText(url)
        if (uri.isOpaque) return url
        val authority = uri.rawAuthority
        val userInfo = uri.rawUserInfo
        val keptAuthority = if (authority != null && userInfo != null) authority.removePrefix("$userInfo@") else authority
        val onSite = authority == null || uri.host?.let(::isSiteHost) == true
        val path = uri.rawPath.orEmpty()
        val query = uri.rawQuery
        val keptPath = if (onSite) strippedPath(path) else path
        val keptQuery = if (onSite) strippedQuery(query) else query
        if (keptPath == path && keptQuery == query && keptAuthority == authority) return url
        return buildString {
            uri.scheme?.let { append(it).append(':') }
            keptAuthority?.let { append("//").append(it) }
            append(keptPath)
            keptQuery?.let { append('?').append(it) }
            uri.rawFragment?.let { append('#').append(it) }
        }
    }

    /**
     * The string form, for text that is not one URL. The backend applies the same expressions, so
     * a report version computed after it matches the backend's (`MoodlePageTextVersions.json`).
     */
    fun strippedText(value: String): String = TEXT_RULES.fold(value) { text, (rule, replacement) ->
        rule.replace(text, replacement)
    }

    /**
     * [html] with every Moodle credential removed from its attributes, its text and its other
     * nodes, or null when it cannot be parsed.
     */
    fun strippedHtml(html: String): String? {
        val document = runCatching { Jsoup.parseBodyFragment(html) }.getOrNull() ?: return null
        document.outputSettings().prettyPrint(false)
        val body = document.body()
        for (element in body.allElements) {
            scrubAttributes(element)
            for (node in element.childNodes()) {
                when (node) {
                    is TextNode -> node.wholeText.let { text -> strippedText(text).takeIf { it != text }?.let(node::text) }
                    is DataNode -> node.wholeData.let { data -> strippedText(data).takeIf { it != data }?.let(node::setWholeData) }
                    is Comment -> node.data.let { data -> strippedText(data).takeIf { it != data }?.let(node::setData) }
                }
            }
        }
        return body.html()
    }

    private fun scrubAttributes(element: Element) {
        for (attribute in element.attributes().asList()) {
            val value = attribute.value
            val scrubbed = if (attribute.key.lowercase() in URL_ATTRIBUTES) {
                val trimmed = value.trim()
                stripped(trimmed).takeIf { it != trimmed } ?: value
            } else {
                strippedText(value)
            }
            if (scrubbed != value) element.attr(attribute.key, scrubbed)
        }
    }

    /** Whether [host] is the site's, in any case, a trailing dot or IPv6 brackets aside. */
    private fun isSiteHost(host: String): Boolean =
        pinHostName(host.removeSurrounding("[", "]")) == pinHostName(MoodleSite.host)

    private fun strippedPath(path: String): String {
        val segments = path.split('/').toMutableList()
        var index = 0
        while (index < segments.size) {
            val name = percentDecoded(segments[index]).lowercase()
            when {
                name == "wstoken" && index + 1 < segments.size -> repeat(2) { segments.removeAt(index) }
                name == "tokenpluginfile.php" && index + 1 < segments.size -> {
                    segments[index] = "pluginfile.php"
                    segments.removeAt(index + 1)
                    index++
                }
                else -> index++
            }
        }
        return segments.joinToString("/")
    }

    /** [query] without its credential items, or null when none is left; as written when it had none. */
    private fun strippedQuery(query: String?): String? {
        query ?: return null
        val items = query.split('&')
        val kept = items.filterNot { percentDecoded(it.substringBefore('=')).lowercase() in PARAMETER_NAMES }
        if (kept.size == items.size) return query
        return kept.takeIf { it.isNotEmpty() }?.joinToString("&")
    }

    /** [value] percent-decoded, a `+` kept; as it is when its escapes are malformed. */
    internal fun percentDecoded(value: String): String =
        runCatching { java.net.URLDecoder.decode(value.replace("+", "%2B"), "UTF-8") }.getOrDefault(value)

    private val PARAMETER_NAMES = setOf("token", "wstoken")

    private val URL_ATTRIBUTES = setOf("href", "src", "poster", "data", "action", "cite", "background")

    private val TEXT_RULES: List<Pair<Regex, String>> = listOf(
        """/tokenpluginfile\.php/[^/?#"'\s<>]+/""" to "/pluginfile.php/",
        """/wstoken/[^/?#"'\s<>]+""" to "",
        """(?:&amp;|&)(?:ws)?token=[^&#"'\s<>]*""" to "",
        """\?(?:ws)?token=[^&#"'\s<>]*(?:&amp;|&)""" to "?",
        """\?(?:ws)?token=[^&#"'\s<>]*""" to "",
    ).map { (pattern, replacement) -> Regex(pattern, RegexOption.IGNORE_CASE) to replacement }
}
