package org.ntust.app.tigerduck.ui.screen.mail

import java.net.IDN
import java.net.URLDecoder

/** The same-URL key the open mail's remote-image allowlist compares URLs by ([SchoolMailMessageViewModel.normalizedHref]). */
internal object MailHref {
    /**
     * Lenient like [MailWarnings]' own host extraction (`URL_HOST`): the host is "whatever
     * comes after `scheme://[userinfo@]` up to the next `/`, `?`, `#` or `:`", never
     * validated against `java.net.URI`'s stricter reg-name grammar. `URI.getHost()` returns
     * null for a host `java.net.URI` refuses to parse -- an underscore is enough -- which
     * previously fell through this whole function to a "different from everything" fallback
     * instead of comparing against **a** host, the same host WebView itself reports.
     *
     * [RegexOption.DOT_MATCHES_ALL] plus possessive quantifiers (`*+`/`++`) on every group:
     * without them, a line terminator (e.g. inside the fragment) makes `.` fail to match,
     * and the engine then backtracks across this pattern's several optional groups hunting
     * for an alternative split -- quadratic on a long attacker-controlled string (an image
     * URL flows through here on the main thread, via the remembered allowlist). Every group
     * here is unambiguous with its neighbor (each character class excludes the delimiter
     * that starts the next group), so a possessive quantifier never rejects a match a greedy
     * one would have found -- it only forecloses backtracking that could never have
     * succeeded anyway. The port group additionally requires at least one digit (`[0-9]++`,
     * not `[0-9]*+`): a bare `:` with no digits after it is not a port at all, so it's left
     * for the path group to absorb instead of being parsed as an empty one.
     */
    private val URL_PARTS = Regex(
        """^([a-zA-Z][a-zA-Z0-9+.\-]*+)://(?:[^/?#@]*+@)?([^/?#:]*+)(?::([0-9]++))?([^?#]*+)(\?[^#]*+)?(#.*+)?$""",
        RegexOption.DOT_MATCHES_ALL,
    )

    // scheme://[userinfo@]host[:port|/path|?query|#fragment...], host captured separately so
    // it can be punycode-encoded before URL_PARTS ever sees it (see parseUrl).
    private val AUTHORITY_HOST = Regex("""^([a-zA-Z][a-zA-Z0-9+.-]*://(?:[^/?#@]*@)?)([^/?#:]+)(.*)$""", RegexOption.DOT_MATCHES_ALL)

    private val SCHEME_PREFIX = Regex("""^([a-zA-Z][a-zA-Z0-9+.-]*):""")

    private data class UrlParts(val scheme: String, val host: String, val port: Int?, val path: String, val query: String, val fragment: String)

    /**
     * Splits [raw] the way [normalized] needs (used only for the remote-image allowlist
     * -- link matching addresses by index instead, see [SchoolMailMessageViewModel.linkTarget]), or null for anything
     * that isn't a `scheme://...` URL (e.g. `mailto:`) or ends up with no host at all. Two
     * WebView/Chromium quirks are folded in before the lenient host/path split, since a
     * mail's own un-normalized markup needs to match the href WebView hands back on tap:
     * - for a "special" scheme (`http`/`https`), a backslash anywhere in the URL is
     *   equivalent to a forward slash (WHATWG URL Standard) -- `https://evil.example\ntust`
     *   is `https://evil.example/ntust`, not a URL with a literal backslash in its path;
     * - a Unicode host is punycode-encoded ([IDN.toASCII]) so it matches the ASCII form
     *   WebView always reports.
     */
    private fun parseUrl(raw: String): UrlParts? {
        val trimmed = raw.trim()
        val scheme = SCHEME_PREFIX.find(trimmed)?.groupValues?.get(1)?.lowercase()
        val backslashFolded = if (scheme == "http" || scheme == "https") trimmed.replace('\\', '/') else trimmed
        val ascii = toAsciiAuthority(backslashFolded)
        val m = URL_PARTS.find(ascii) ?: return null
        val parsedScheme = m.groupValues[1].lowercase()
        val host = m.groupValues[2].lowercase()
        if (host.isEmpty()) return null
        val port = m.groupValues[3].takeIf { it.isNotEmpty() }?.toIntOrNull()?.takeIf { it != defaultPort(parsedScheme) }
        val path = canonicalPath(m.groupValues[4]).ifEmpty { "/" }
        val query = m.groupValues[5].takeIf { it.isNotEmpty() }?.let { "?" + canonicalPath(it.removePrefix("?")) }.orEmpty()
        val fragment = m.groupValues[6].takeIf { it.isNotEmpty() }?.let { "#" + canonicalPath(it.removePrefix("#")) }.orEmpty()
        return UrlParts(parsedScheme, host, port, path, query, fragment)
    }

    /**
     * A same-URL key tolerant of WebView's own URL normalization: lowercase scheme and host
     * -- **never** the path, which stays case-sensitive -- "/" for an empty path, default
     * http(s) port dropped, and the path/query/fragment run through [canonicalPath] so a raw
     * space or non-ASCII character compares equal to Chromium's percent-encoded form of the
     * same character. Falls back to a trimmed, lowercased copy of the raw string for anything
     * that isn't a `scheme://...` URL at all (e.g. `mailto:`) so those still compare equal
     * when identical.
     */
    fun normalized(raw: String): String {
        val trimmed = raw.trim()
        val parts = parseUrl(trimmed) ?: return trimmed.lowercase()
        return buildString {
            append(parts.scheme).append("://").append(parts.host)
            if (parts.port != null) append(':').append(parts.port)
            append(parts.path).append(parts.query).append(parts.fragment)
        }
    }

    private fun toAsciiAuthority(s: String): String {
        val match = AUTHORITY_HOST.find(s) ?: return s
        val (prefix, host, rest) = match.destructured
        if (host.isEmpty() || host.all { it.code < 0x80 }) return s
        return prefix + runCatching { IDN.toASCII(host) }.getOrDefault(host) + rest
    }

    private fun defaultPort(scheme: String): Int = when (scheme) {
        "http" -> 80
        "https" -> 443
        else -> -1
    }

    private fun decodePercent(s: String): String = runCatching { URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)

    // Unreserved (RFC 3986) plus the sub-delims and structural characters a path, query or
    // fragment carries literally; everything else -- space, control characters, quotes,
    // angle/curly brackets and any non-ASCII byte -- is exactly what Chromium's own percent-
    // encode sets cover, so it's percent-encoded here the same way.
    private const val PATH_SAFE = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~!$&'()*+,;=:@/?#"

    /**
     * Decodes any existing percent-encoding first, then re-encodes: this way a raw space, a
     * raw non-ASCII character and an already-percent-encoded form of either all converge on
     * the identical canonical output, the way Chromium's own URL canonicalization does,
     * instead of only matching when both sides happened to already agree on encoding.
     */
    private fun canonicalPath(raw: String): String {
        if (raw.isEmpty()) return raw
        val decoded = decodePercent(raw)
        val bytes = decoded.toByteArray(Charsets.UTF_8)
        val needsEncoding = bytes.any { (it.toInt() and 0xFF).toChar() !in PATH_SAFE }
        if (!needsEncoding) return decoded
        return buildString {
            for (byte in bytes) {
                val c = (byte.toInt() and 0xFF)
                if (c.toChar() in PATH_SAFE) append(c.toChar()) else append('%').append("%02X".format(c))
            }
        }
    }
}
