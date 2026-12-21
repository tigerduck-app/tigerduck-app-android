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
     * leaving the app, every scheme and port of the site's host counts as the site's.
     *
     * The address as OkHttp and a browser read it is scrubbed too: a backslash before its query is
     * a slash to them, java.net.URI may read another host, and they resolve dot segments. It is
     * taken as the site's wherever the reading as written takes it so (a relative `https:path`
     * among them). Where [written] has a backslash there or another host to java.net.URI, the
     * result is their reading, scrubbed; otherwise it stays as written unless, read their way, it
     * differs from their reading scrubbed, which then goes instead.
     */
    fun stripped(written: String, wholeHost: Boolean = false): String {
        // A browser skips any run of slashes or backslashes after a web scheme to the authority,
        // which java.net.URI reads as a path: user information there goes too.
        val url = USER_AFTER_SLASHES.replace(written, "$1")
        val asWritten = strippedAsWritten(url, wholeHost)
        val read = url.toHttpUrlOrNull() ?: return asWritten.text
        val browserForm = read.toString()
        if (browserForm == url) return asWritten.text
        val clean = strippedAsWritten(browserForm, wholeHost, site = asWritten.onSite).text
        if (hasBackslashInPath(url) || readsAnotherHost(url, read)) return clean
        return if (asWritten.text.toHttpUrlOrNull()?.toString() == clean) asWritten.text else clean
    }

    /** What the scrub made of a URL, and whether it took it as the site's. */
    private class Scrubbed(val text: String, val onSite: Boolean)

    /** Whether [url] has a backslash before its query or fragment, which a browser reads as a slash. */
    internal fun hasBackslashInPath(url: String): Boolean = '\\' in url.substringBefore('?').substringBefore('#')

    /**
     * [stripped] of [url] as java.net.URI, or where it reads nothing the fallback, reads it; with
     * [site], taken as the site's whatever its host.
     */
    private fun strippedAsWritten(url: String, wholeHost: Boolean, site: Boolean = false): Scrubbed {
        val uri = runCatching { URI(url) }.getOrNull() ?: return strippedUnparsed(url, wholeHost, site)
        // `https:path` with no slashes reads, in a browser, on the page's own origin: relative.
        if (uri.isOpaque) {
            val relative = uri.scheme.equals("https", ignoreCase = true)
            return Scrubbed(if (relative) "${uri.scheme}:" + strippedReference(url.substringAfter(':')) else url, relative)
        }
        val authority = uri.rawAuthority
        // From the authority as written: one java.net.URI keeps as a registry name, such as an
        // escaped host's, has no user information of its own.
        val keptAuthority = authority?.substringAfterLast('@')
        val onSite = site || keptAuthority == null || isSiteAuthority(uri.scheme, keptAuthority, wholeHost)
        val path = uri.rawPath.orEmpty()
        val query = uri.rawQuery
        val keptPath = if (onSite) strippedPath(path) else path
        val keptQuery = if (onSite) strippedQuery(query) else query
        if (keptPath == path && keptQuery == query && keptAuthority == authority) return Scrubbed(url, onSite)
        return Scrubbed(
            buildString {
                uri.scheme?.let { append(it).append(':') }
                keptAuthority?.let { append("//").append(it) }
                append(keptPath)
                keptQuery?.let { append('?').append(it) }
                uri.rawFragment?.let { append('#').append(it) }
            },
            onSite,
        )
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
     * Whether the host java.net.URI reads in [url], or, where it reads nothing, a reader that
     * ends the authority only at `/`, `?` or `#`, is another than the one OkHttp read ([read]): a
     * backslash ends it to OkHttp and a browser. None read, as for `https:path`, is no other.
     */
    private fun readsAnotherHost(url: String, read: HttpUrl): Boolean {
        val uri = runCatching { URI(url) }.getOrNull()
        val authority = if (uri != null) uri.rawAuthority else URI_AUTHORITY.find(url)?.groups?.get(2)?.value
        val hostPort = authority?.substringAfterLast('@') ?: return false
        val host = "https://$hostPort/".toHttpUrlOrNull()?.host ?: return true
        return pinHostName(host) != pinHostName(read.host)
    }

    /**
     * [url], which `java.net.URI` does not read, without user information, and on the site, or
     * relative, without its credential items (escaped names too) and segments.
     */
    private fun strippedUnparsed(url: String, wholeHost: Boolean, site: Boolean): Scrubbed {
        val match = AUTHORITY.find(url)
        val authority = match?.groups?.get(2)
        val hostPort = authority?.value?.substringAfterLast('@')
        val kept = if (authority != null && hostPort != null) url.replaceRange(authority.range, hostPort) else url
        if (!site && hostPort != null && !isSiteAuthority(match.groups[1]?.value, hostPort, wholeHost)) return Scrubbed(kept, false)
        val start = if (authority != null && hostPort != null) authority.range.first + hostPort.length else 0
        return Scrubbed(kept.take(start) + strippedReference(kept.drop(start)), true)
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
     * case, as iOS's `stripped` reads it. A backslash separates segments as a slash does, raw, as a
     * browser reads it, or escaped at any depth [decodedForms] reads, as a server may decode it;
     * the separators kept stay as written.
     */
    private fun strippedPath(path: String): String {
        val segments = SEGMENT_SEPARATOR.split(path)
        // separators[i] stands between segments[i] and segments[i + 1].
        val separators = SEGMENT_SEPARATOR.findAll(path).map { it.value }.toList()
        // One pass: a kept segment keeps the separator before it, but for the first one kept.
        val out = StringBuilder(path.length)
        var first = true
        fun keep(at: Int, text: String) {
            if (!first) out.append(separators[at - 1])
            out.append(text)
            first = false
        }
        // The segment a marker at [at] takes as its value: the next one not empty, past any empty
        // ones a doubled or trailing separator leaves; else the next one; null at the end. Asked
        // only at a marker, and the pass goes on after its value, so no segment is scanned twice.
        fun valueAt(at: Int): Int? =
            (at + 1 until segments.size).firstOrNull { segments[it].isNotEmpty() } ?: (at + 1).takeIf { it < segments.size }
        var index = 0
        while (index < segments.size) {
            val segment = segments[index]
            val names = if (segment.isEmpty()) emptyList() else decodedForms(segment).map { it.lowercase() }
            val whole = PATH_MARKERS.firstOrNull { it in names }
            val hidden = if (whole != null || segment.isEmpty()) null else hiddenMarker(segment)
            val marker = whole ?: hidden?.first
            // A marker parted from its value only by a decoding keeps its value in its own segment.
            val value = if (marker == null || hidden?.second == true) null else valueAt(index)
            when {
                marker == null || (whole != null && value == null) -> keep(index, segment)
                // The marker and its value go, with any empty segment between; the separator after
                // the value stays. A hidden marker goes with its whole segment.
                marker == "wstoken" -> index = value ?: index
                // The key's path is pluginfile.php's, its key gone.
                else -> {
                    keep(index, "pluginfile.php")
                    index = value ?: index
                }
            }
            index++
        }
        return out.toString()
    }

    /**
     * The credential marker, `wstoken` or `tokenpluginfile.php`, that a decoded form of [segment]
     * holds among the parts a slash or backslash it decodes to makes, as in `wstoken%255%43<token>`,
     * and whether its value is among them too: a part not empty after it, so a form ending in a
     * separator, such as `wstoken%2F`, leaves its value to the next segment; null for none.
     */
    private fun hiddenMarker(segment: String): Pair<String, Boolean>? {
        for (form in decodedForms(segment)) {
            val parts = form.split('/', '\\')
            if (parts.size < 2) continue
            val at = parts.indexOfFirst { it.lowercase() in PATH_MARKERS }
            if (at >= 0) return parts[at].lowercase() to parts.drop(at + 1).any { it.isNotEmpty() }
        }
        return null
    }

    private val PATH_MARKERS = setOf("wstoken", "tokenpluginfile.php")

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

    /**
     * A path run in text: `/` or `\` and segments, up to a query, a fragment, a space, a quote or a
     * bracket. One class after the first separator, with no repeated group: java.util.regex repeats
     * a group by recursion, which a long run of slashes would take past the stack.
     */
    private val PATH_RUN = Regex("""[/\\][^?#"'\s<>]*""")

    /** A path's segment separator: a slash, or a backslash raw or escaped up to three times. */
    private val SEGMENT_SEPARATOR = Regex("""/|\\|%(?:25){0,2}5[Cc]""")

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
