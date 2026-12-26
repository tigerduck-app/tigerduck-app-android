package org.ntust.app.tigerduck.network.moodle

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Comment
import org.jsoup.nodes.DataNode
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import org.ntust.app.tigerduck.shared.tls.pinHostName

/**
 * The places a Moodle credential rides in a URL: `token`, `wstoken` and `privatetoken` parameters, a
 * `/wstoken/<token>` segment, the private access key in `/tokenpluginfile.php/<key>/`, and the
 * one-time `key` of an `autologin.php` link. Every address the app keeps, opens or shares goes
 * through here. Ported from iOS `MoodleCredentialScrub`.
 *
 * An address is read once, as OkHttp and a browser read it, and scrubbed in that form. Only a
 * credential in its plain place is taken out; a path that names one in any other way, at any of
 * its decoded forms, is not picked apart but dropped whole, the site's front page left.
 */
object MoodleCredentialScrub {

    /**
     * A site [url] without its credentials, as OkHttp and a browser read it; one that carries none
     * is as written, but for a backslash in its path, which goes as the slash they read. Any other
     * site's URL loses only its user information, which every URL loses. The site's are those on
     * its origin (https, its host and its port) and relative ones; with [wholeHost], for an address
     * the app keeps or a link leaving it, every scheme and port of the site's host counts. The host
     * is always the one read in [url].
     */
    fun stripped(url: String, wholeHost: Boolean = false): String =
        scrubbed(url, wholeHost) ?: if (hasBackslashInPath(url)) url.toHttpUrlOrNull()?.toString() ?: url else url

    /** A link of the site's host as it leaves the app, for a browser or another app: [stripped] over every scheme and port of the host. */
    fun strippedLeaving(url: String): String = stripped(url, wholeHost = true)

    /** Whether [url] is what the scrub leaves of an address it dropped: the site's front page, on any port. */
    fun isDropped(url: String): Boolean =
        url.toHttpUrlOrNull()?.let { isSite(it, wholeHost = true) && it == frontPage(it) } == true

    /** Whether [url] has a backslash before its query or fragment, which a browser reads as a slash. */
    internal fun hasBackslashInPath(url: String): Boolean = '\\' in url.substringBefore('?').substringBefore('#')

    /** [url] without what [stripped] takes out, or null when it carries nothing to take. */
    private fun scrubbed(url: String, wholeHost: Boolean): String? {
        val site = "${MoodleSite.origin}/".toHttpUrl()
        // On its own first where no page's address stands behind it: `https:host/x` names a host there.
        val read = (if (wholeHost) url.toHttpUrlOrNull() else null) ?: site.resolve(url) ?: return scrubbedUnread(url, wholeHost)
        val onSite = isSite(read, wholeHost)
        val clean = if (onSite) cleaned(read) else withoutUser(read)
        // What a dot segment takes out of the path as read is still in the address as written.
        if (clean == read && !(onSite && namesCredential(url))) return null
        if (HAS_AUTHORITY.containsMatchIn(url)) return clean.toString()
        // A relative one stays relative, unless what is left is empty, which is no link, or would read as another address.
        val rooted = clean.toString().removePrefix(frontPage(clean).toString().removeSuffix("/"))
        val relative = if (url.trimStart().startsWith('/') || url.trimStart().startsWith('\\')) rooted else rooted.removePrefix("/")
        return relative.takeIf { it.isNotEmpty() && site.resolve(it) == clean } ?: clean.toString()
    }

    /** [read], an address of the site, without its credentials: its front page when its path is ambiguous. */
    private fun cleaned(read: HttpUrl): HttpUrl {
        if (isAutologin(read)) {
            // Without its key the link only fails: the page it goes on to opens as any other does.
            val page = read.queryParameter("urltogo")?.let(read::resolve)
            return if (page == null || page.host != read.host || isAutologin(page)) frontPage(read) else cleaned(page)
        }
        val segments = strippedSegments(read.encodedPathSegments) ?: return frontPage(read)
        val clean = withoutUser(read).newBuilder()
            .encodedPath(segments.joinToString("/", prefix = "/"))
            .encodedQuery(strippedQuery(read.encodedQuery))
            .encodedFragment(read.encodedFragment?.takeUnless(::namesCredential))
            .build()
        return if (isAutologin(clean)) frontPage(read) else clean
    }

    private fun withoutUser(url: HttpUrl): HttpUrl =
        if (url.username.isEmpty() && url.password.isEmpty()) url else url.newBuilder().username("").password("").build()

    private fun frontPage(url: HttpUrl): HttpUrl = withoutUser(url).newBuilder().encodedPath("/").query(null).fragment(null).build()

    /** Whether [url] is Moodle's one-time sign-in link, its path read as leniently as a server might. */
    private fun isAutologin(url: HttpUrl): Boolean {
        val path = decodedForms(url.encodedPath).last().lowercase().split('/', '\\').filter { it.isNotEmpty() }
        return path.take(AUTOLOGIN.size).map { it.substringBefore(';') } == AUTOLOGIN
    }

    /**
     * [url], which OkHttp does not read, such as one of another scheme, without user information;
     * on the site's host, or with none, one that names a credential goes, but for its host.
     */
    private fun scrubbedUnread(url: String, wholeHost: Boolean): String? {
        val match = AUTHORITY.find(url)
        val authority = match?.groups?.get(2) ?: return if (namesCredential(url)) "" else null
        val hostPort = authority.value.substringAfterLast('@')
        val kept = url.replaceRange(authority.range, hostPort)
        val drops = isSiteAuthority(match.groups[1]?.value, hostPort, wholeHost) && namesCredential(kept)
        return (if (drops) kept.take(authority.range.first + hostPort.length) + "/" else kept).takeIf { it != url }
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
     * taken as the site's: each relative URL by [scrubbed], then what is left by the string form
     * and as query items, escaped or behind doubled `&amp;`s.
     */
    private fun strippedRest(text: String): String {
        val urls = RELATIVE_IN_TEXT.replace(text) { run -> scrubbed(run.value, wholeHost = false) ?: run.value }
        val bare = AMP_TOKEN.replace(strippedText(urls), "")
        return QUERY_RUN.replace(bare) { run -> strippedQuery(run.value.drop(1))?.let { "?$it" }.orEmpty() }
    }

    /**
     * Whether a URL of [scheme] (none for a scheme-relative one) and [hostPort], `host[:port]` as
     * written, is on the site's origin: its host read as OkHttp reads it (escapes decoded,
     * lowercased, IDN), a trailing dot aside, and its port, 443 when none; with [wholeHost], its
     * host alone, any scheme or port.
     */
    private fun isSiteAuthority(scheme: String?, hostPort: String, wholeHost: Boolean = false): Boolean {
        if (!wholeHost && scheme != null && !scheme.equals("https", ignoreCase = true)) return false
        return "https://$hostPort/".toHttpUrlOrNull()?.let { isSite(it, wholeHost) } == true
    }

    /** Whether [url] is on the site's origin, a trailing dot of its host aside; with [wholeHost], on its host, any scheme or port. */
    private fun isSite(url: HttpUrl, wholeHost: Boolean): Boolean =
        pinHostName(url.host) == pinHostName(MoodleSite.host) && (wholeHost || url.isHttps && url.port == MoodleSite.port)

    /**
     * A path's [segments] without a `wstoken` and its value, and with `tokenpluginfile.php` and its
     * key as `pluginfile.php`, the marker read at any of its decoded forms, as iOS's `stripped`
     * reads it, and its value the next segment not empty. Null when they are ambiguous: a value
     * that is no plain key, or a segment that names a credential in any other way.
     */
    private fun strippedSegments(segments: List<String>): List<String>? {
        val kept = ArrayList<String>(segments.size)
        var index = 0
        while (index < segments.size) {
            val segment = segments[index++]
            val marker = decodedForms(segment).map { it.lowercase() }.firstOrNull { it in PATH_MARKERS }
            if (marker == null) {
                if (namesCredential(segment)) return null
                kept += segment
                continue
            }
            while (index < segments.size && segments[index].isEmpty()) index++
            val value = segments.getOrNull(index++)
            when {
                // Nothing after it: a name of its own.
                value == null -> kept += segment
                !PLAIN_KEY.matches(value) || value.lowercase() in PATH_MARKERS -> return null
                marker == KEY_SCRIPT -> kept += "pluginfile.php"
            }
        }
        return kept
    }

    /** Whether [value] names a credential between separators, or as a query item, at any of its decoded forms. */
    private fun namesCredential(value: String): Boolean = decodedForms(value).any(CREDENTIAL::containsMatchIn)

    /** [query] without the items that name a credential, or null when none is left; as written when it had none. */
    private fun strippedQuery(query: String?): String? {
        query ?: return null
        val items = query.split('&')
        val kept = items.filterNot { item -> item.lowercase() in PARAMETER_NAMES || namesCredential(item) }
        if (kept.size == items.size) return query
        return kept.takeIf { it.isNotEmpty() }?.joinToString("&")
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
     * A relative URL in text: from a `/` or `\`, the last of a run of them, up to a space, a quote or
     * a bracket. No repeated group: java.util.regex repeats one by recursion, which a long run of
     * slashes would take past the stack.
     */
    private val RELATIVE_IN_TEXT = Regex("""[/\\](?![/\\])[^"'\s<>]*""")

    /** A query run in text: a `?` and what follows up to a space, quote, bracket or fragment. */
    private val QUERY_RUN = Regex("""\?[^\s#"'<>]*""")

    /** A token item behind an `&` escaped more than once, which the string form's `&amp;` misses. */
    private val AMP_TOKEN = Regex("""&(?:amp;)+(?:ws)?token=[^&#"'\s<>]*""", RegexOption.IGNORE_CASE)

    /**
     * A URL's scheme, if any, and its authority, user information included, spaces in it too, past
     * any run of slashes or backslashes and up to the next, as a browser reads them.
     */
    private val AUTHORITY = Regex("""^\s*(?:([A-Za-z][A-Za-z0-9+.-]*):)?[/\\]{2,}([^/\\?#]*)""")

    /** An address that names its scheme or its host, rather than a relative one. */
    private val HAS_AUTHORITY = Regex("""^\s*(?:[A-Za-z][A-Za-z0-9+.-]*:|[/\\]{2})""")

    private const val KEY_SCRIPT = "tokenpluginfile.php"

    private val PATH_MARKERS = setOf("wstoken", KEY_SCRIPT)

    /** Moodle's sign-in for the app's links, whose `key` signs in once. */
    private val AUTOLOGIN = listOf("admin", "tool", "mobile", "autologin.php")

    /** What a marker's value may be to be taken out with it: the letters and digits Moodle makes a token or key of. */
    private val PLAIN_KEY = Regex("[A-Za-z0-9_-]+")

    /** A path marker between separators, or a credential's query item. */
    private val CREDENTIAL = Regex(
        """(?:^|[/\\?&;])(?:(?:wstoken|tokenpluginfile\.php)(?:$|[/\\?&;=])|(?:ws|private)?token=)""",
        RegexOption.IGNORE_CASE,
    )

    private val PARAMETER_NAMES = setOf("token", "wstoken", "privatetoken")

    private val URL_ATTRIBUTES = setOf("href", "src", "poster", "data", "action", "cite", "background")

    private val TEXT_RULES: List<Pair<Regex, String>> = listOf(
        """/tokenpluginfile\.php/[^/?#"'\s<>]+/""" to "/pluginfile.php/",
        """/wstoken/[^/?#"'\s<>]+""" to "",
        """(?:&amp;|&)(?:ws)?token=[^&#"'\s<>]*""" to "",
        """\?(?:ws)?token=[^&#"'\s<>]*(?:&amp;|&)""" to "?",
        """\?(?:ws)?token=[^&#"'\s<>]*""" to "",
    ).map { (pattern, replacement) -> Regex(pattern, RegexOption.IGNORE_CASE) to replacement }
}
