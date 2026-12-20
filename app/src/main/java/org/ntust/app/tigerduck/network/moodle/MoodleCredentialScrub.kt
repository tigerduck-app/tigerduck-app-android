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
     * `/pluginfile.php/`; any other URL loses only its user information, which every URL loses.
     * The site's are those on its origin (https, its host and its port) and relative ones. Names
     * and segments compare after percent-decoding. One that does not parse loses its user
     * information and, on the site, what the string form removes ([strippedText]).
     */
    fun stripped(url: String): String {
        val uri = runCatching { URI(url) }.getOrNull() ?: return strippedUnparsed(url)
        if (uri.isOpaque) return url
        val authority = uri.rawAuthority
        val userInfo = uri.rawUserInfo
        val keptAuthority = if (authority != null && userInfo != null) authority.removePrefix("$userInfo@") else authority
        val onSite = authority == null || isSiteOrigin(uri.scheme, uri.host, uri.port)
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

    /** [url], which `java.net.URI` does not read, without user information, and scrubbed as text on the site. */
    private fun strippedUnparsed(url: String): String {
        val match = AUTHORITY.find(url) ?: return strippedText(url)
        val authority = match.groups[2] ?: return strippedText(url)
        val hostPort = authority.value.substringAfterLast('@')
        val kept = url.replaceRange(authority.range, hostPort)
        val host = if (hostPort.startsWith("[")) hostPort.substringBefore(']') + "]" else hostPort.substringBefore(':')
        val port = hostPort.removePrefix(host).removePrefix(":").toIntOrNull() ?: -1
        return if (isSiteOrigin(match.groups[1]?.value, host, port)) strippedText(kept) else kept
    }

    /** Whether a URL of [scheme] (none for a scheme-relative one), [host] and [port] (-1 for none) is on the site's origin. */
    private fun isSiteOrigin(scheme: String?, host: String?, port: Int): Boolean {
        if (scheme != null && !scheme.equals("https", ignoreCase = true)) return false
        if (host.isNullOrEmpty()) return false
        return pinHostName(host.removeSurrounding("[", "]")) == pinHostName(MoodleSite.host) &&
            (if (port == -1) HTTPS_PORT else port) == MoodleSite.port
    }

    private fun strippedPath(path: String): String {
        val segments = path.split('/').toMutableList()
        var index = 0
        while (index < segments.size) {
            val name = lenientPercentDecoded(segments[index]).lowercase()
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
        val kept = items.filterNot { lenientPercentDecoded(it.substringBefore('=')).lowercase() in PARAMETER_NAMES }
        if (kept.size == items.size) return query
        return kept.takeIf { it.isNotEmpty() }?.joinToString("&")
    }

    /** [value] with each valid escape decoded as UTF-8 and every other character, a `+` or a lone `%` among them, as it is. */
    internal fun lenientPercentDecoded(value: String): String {
        if ('%' !in value) return value
        val out = StringBuilder(value.length)
        val bytes = java.io.ByteArrayOutputStream()
        fun flush() {
            if (bytes.size() == 0) return
            out.append(bytes.toByteArray().toString(Charsets.UTF_8))
            bytes.reset()
        }
        var index = 0
        while (index < value.length) {
            val high = value.getOrNull(index + 1)?.digitToIntOrNull(16)
            val low = value.getOrNull(index + 2)?.digitToIntOrNull(16)
            if (value[index] == '%' && high != null && low != null) {
                bytes.write(high * 16 + low)
                index += 3
            } else {
                flush()
                out.append(value[index])
                index++
            }
        }
        flush()
        return out.toString()
    }

    private const val HTTPS_PORT = 443

    /** A URL's scheme, if any, and its authority, user information included. */
    private val AUTHORITY = Regex("""^\s*(?:([A-Za-z][A-Za-z0-9+.-]*):)?//([^/?#\s]*)""")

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
