package org.ntust.app.tigerduck.network.moodle

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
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
     * information and, on the site, what the string form removes ([strippedText]). [written] may
     * have any run of slashes after a web scheme, as a browser reads it. With [wholeHost], for a link
     * leaving the app, every scheme and port of the site's host counts as the site's. The host is
     * the one OkHttp and a browser read: where java.net.URI or the fallback would read another, as
     * past a backslash, which ends the authority to them, the address as OkHttp writes it out is
     * the one scrubbed.
     */
    fun stripped(written: String, wholeHost: Boolean = false): String {
        // A browser skips any run of slashes or backslashes after a web scheme to the authority,
        // which java.net.URI reads as a path: user information there goes too.
        val url = USER_AFTER_SLASHES.replace(written, "$1")
        val parsed = runCatching { URI(url) }.getOrNull()
        url.toHttpUrlOrNull()?.let { read ->
            val canonical = read.toString()
            if (canonical != url && readsAnotherHost(parsed, url, read)) return stripped(canonical, wholeHost)
        }
        val uri = parsed ?: return strippedUnparsed(url, wholeHost)
        // `https:path` with no slashes reads, in a browser, on the page's own origin: relative.
        if (uri.isOpaque) return if (uri.scheme.equals("https", ignoreCase = true)) "${uri.scheme}:" + strippedReference(url.substringAfter(':')) else url
        val authority = uri.rawAuthority
        // From the authority as written: one java.net.URI keeps as a registry name, such as an
        // escaped host's, has no user information of its own.
        val keptAuthority = authority?.substringAfterLast('@')
        val onSite = keptAuthority == null || isSiteAuthority(uri.scheme, keptAuthority, wholeHost)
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
                    is TextNode -> node.wholeText.let { text -> strippedFreeText(text).takeIf { it != text }?.let(node::text) }
                    is DataNode -> node.wholeData.let { data -> strippedFreeText(data).takeIf { it != data }?.let(node::setWholeData) }
                    is Comment -> node.data.let { data -> strippedFreeText(data).takeIf { it != data }?.let(node::setData) }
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
                strippedFreeText(value)
            }
            if (scrubbed != value) element.attr(attribute.key, scrubbed)
        }
    }

    /**
     * A link of the site's host as it leaves the app, for a browser or another app: [stripped] over
     * every scheme and port of the host. Its host is the one OkHttp and a browser read in [url];
     * were it ever another, that host's front page goes instead, nothing else of [url] with it.
     */
    fun strippedLeaving(url: String): String {
        val scrubbed = stripped(url, wholeHost = true)
        val read = url.toHttpUrlOrNull() ?: return scrubbed
        val host = scrubbed.toHttpUrlOrNull()?.host
        if (host != null && pinHostName(host) == pinHostName(read.host)) return scrubbed
        return read.newBuilder().username("").password("").encodedPath("/").query(null).fragment(null).build().toString()
    }

    /**
     * Whether the host java.net.URI read in [url] ([uri]), or, where it read nothing, a reader that
     * ends the authority only at `/`, `?` or `#`, is another than the one OkHttp read ([read]): a
     * backslash ends it to OkHttp and a browser. None read, as for `https:path`, is no other.
     */
    private fun readsAnotherHost(uri: URI?, url: String, read: HttpUrl): Boolean {
        val authority = if (uri != null) uri.rawAuthority else URI_AUTHORITY.find(url)?.groups?.get(2)?.value
        val hostPort = authority?.substringAfterLast('@') ?: return false
        val host = "https://$hostPort/".toHttpUrlOrNull()?.host ?: return true
        return pinHostName(host) != pinHostName(read.host)
    }

    /**
     * [url], which `java.net.URI` does not read, without user information, and on the site, or
     * relative, without its credential items (escaped names too) and segments.
     */
    private fun strippedUnparsed(url: String, wholeHost: Boolean): String {
        val match = AUTHORITY.find(url)
        val authority = match?.groups?.get(2)
        val hostPort = authority?.value?.substringAfterLast('@')
        val kept = if (authority != null && hostPort != null) url.replaceRange(authority.range, hostPort) else url
        if (hostPort != null && !isSiteAuthority(match.groups[1]?.value, hostPort, wholeHost)) return kept
        val start = if (authority != null && hostPort != null) authority.range.first + hostPort.length else 0
        return kept.take(start) + strippedReference(kept.drop(start))
    }

    /** [reference], a path with its query and fragment, without the site's credentials. */
    private fun strippedReference(reference: String): String {
        val fragmentAt = reference.indexOf('#').takeIf { it >= 0 } ?: reference.length
        val target = reference.take(fragmentAt)
        val queryAt = target.indexOf('?')
        val path = if (queryAt < 0) target else target.take(queryAt)
        val query = strippedQuery(if (queryAt < 0) null else target.drop(queryAt + 1))
        return strippedText(strippedPath(path)) + query?.let { "?$it" }.orEmpty() + reference.drop(fragmentAt)
    }

    /**
     * Text that is not one URL, a text node's or an attribute's: each absolute URL in it as
     * [stripped] takes it, so another site's keeps its parameters, and the rest by the string form,
     * relative and bare credentials taken as the site's.
     */
    internal fun strippedFreeText(value: String): String {
        val out = StringBuilder()
        var last = 0
        for (match in URL_IN_TEXT.findAll(value)) {
            out.append(strippedRest(value.substring(last, match.range.first))).append(stripped(match.value))
            last = match.range.last + 1
        }
        return out.append(strippedRest(value.substring(last))).toString()
    }

    /**
     * Text with no absolute or scheme-relative URL in it, its relative URLs and bare query items
     * taken as the site's: the string form, then each query run's credential items, escaped or
     * behind doubled `&amp;`s, too.
     */
    private fun strippedRest(text: String): String {
        val paths = PATH_RUN.replace(AMP_TOKEN.replace(strippedText(text), "")) { run -> strippedPath(run.value) }
        return QUERY_RUN.replace(paths) { run -> strippedQuery(run.value.drop(1))?.let { "?$it" }.orEmpty() }
    }

    /**
     * Whether a URL of [scheme] (none for a scheme-relative one) and [hostPort], `host[:port]` as
     * written, is on the site's origin: its host read as OkHttp reads it (escapes decoded,
     * lowercased, IDN), a trailing dot aside, and its port, 443 when none; with [wholeHost], its
     * host alone, any scheme or port.
     */
    private fun isSiteAuthority(scheme: String?, hostPort: String, wholeHost: Boolean = false): Boolean {
        if (!wholeHost && scheme != null && !scheme.equals("https", ignoreCase = true)) return false
        val url = "https://$hostPort/".toHttpUrlOrNull() ?: return false
        return pinHostName(url.host) == pinHostName(MoodleSite.host) && (wholeHost || url.port == MoodleSite.port)
    }

    /**
     * [path] without a `/wstoken/<token>` pair, and with `/tokenpluginfile.php/<key>/` as
     * `/pluginfile.php/`, each segment read at any of its decoded forms ([decodedForms]), in any
     * case, as iOS's `stripped` reads it.
     */
    private fun strippedPath(path: String): String {
        val segments = path.split('/').toMutableList()
        var index = 0
        while (index < segments.size) {
            val names = decodedForms(segments[index]).map { it.lowercase() }
            when {
                "wstoken" in names && index + 1 < segments.size -> repeat(2) { segments.removeAt(index) }
                "tokenpluginfile.php" in names && index + 1 < segments.size -> {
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
        val kept = items.filterNot { isCredentialItem(it) }
        if (kept.size == items.size) return query
        return kept.takeIf { it.isNotEmpty() }?.joinToString("&")
    }

    /**
     * Whether a query [item]'s name, at any of its decoded forms ([decodedForms], as iOS's
     * `isCredentialName` reads it), in any case and after any doubled `&amp;`'s `amp;`, is a credential's.
     */
    private fun isCredentialItem(item: String): Boolean = decodedForms(item.substringBefore('=')).any { form ->
        var name = form.lowercase()
        while (name.startsWith("amp;")) name = name.removePrefix("amp;")
        name in PARAMETER_NAMES
    }

    /**
     * [value] and each further [lenientPercentDecoded] reading of it, up to three, as iOS's
     * `MoodleCredentialScrub.decodedForms` reads a name or a path segment.
     */
    internal fun decodedForms(value: String): List<String> {
        val forms = mutableListOf(value)
        while (forms.size < 4) {
            val next = lenientPercentDecoded(forms.last())
            if (next == forms.last()) break
            forms += next
        }
        return forms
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

    /**
     * A URL in text, up to a space, quote or bracket: an absolute one (a scheme and `://`), or a
     * scheme-relative one (`//` and a host, not after a scheme or another slash).
     */
    private val URL_IN_TEXT = Regex(
        """(?<![A-Za-z0-9+.-])[A-Za-z][A-Za-z0-9+.-]*://[^\s<>"']+|(?<![A-Za-z0-9+.:/-])//[^\s<>"'/?#]+[^\s<>"']*""",
    )

    /** A path run in text: `/` and segments, up to a query, a fragment, a space, a quote or a bracket. */
    private val PATH_RUN = Regex("""(?:/[^/?#"'\s<>]*)+""")

    /** User information after a web scheme and any run of slashes or backslashes a browser skips. */
    private val USER_AFTER_SLASHES = Regex("""^(\s*(?:https?|wss?|ftp):[/\\]{2,})[^/\\?#@]*@""", RegexOption.IGNORE_CASE)

    /** A query run in text: a `?` and what follows up to a space, quote, bracket or fragment. */
    private val QUERY_RUN = Regex("""\?[^\s#"'<>]*""")

    /** A token item behind an `&` escaped more than once, which the string form's `&amp;` misses. */
    private val AMP_TOKEN = Regex("""&(?:amp;)+(?:ws)?token=[^&#"'\s<>]*""", RegexOption.IGNORE_CASE)

    /**
     * A URL's scheme, if any, and its authority, user information included, spaces in it too, up to
     * a backslash too, where OkHttp and a browser end it.
     */
    private val AUTHORITY = Regex("""^\s*(?:([A-Za-z][A-Za-z0-9+.-]*):)?//([^/\\?#]*)""")

    /** [AUTHORITY] as java.net.URI and readers like it end it: at `/`, `?` or `#` alone. */
    private val URI_AUTHORITY = Regex("""^\s*(?:([A-Za-z][A-Za-z0-9+.-]*):)?//([^/?#]*)""")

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
