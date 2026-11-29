package org.ntust.app.tigerduck.weblogin

import org.ntust.app.tigerduck.AppUrls

/**
 * The code a TigerDuck Web sign-in's QR code carries, which names its pairing (the backend's
 * `docs/web-sessions.md`, "Pairing"). It goes to the backend in a request's body alone, never in a
 * URL the app loads, and is never logged: [toString] leaves it out, so a log line or a crash
 * report that prints a link or a state holding one does not print it either.
 */
class WebLoginCode internal constructor(val value: String) {
    override fun equals(other: Any?): Boolean = other is WebLoginCode && other.value == value

    override fun hashCode(): Int = value.hashCode()

    override fun toString(): String = "WebLoginCode(…)"
}

/**
 * A TigerDuck Web sign-in link, `<site>/WEBLOGIN#<code>`, as read: the site is the one whose page
 * shows the QR code, `https://web.tigerduck.app` or a local web's, and any site's reads the same.
 */
sealed interface WebLoginLink {
    data class Code(val code: WebLoginCode) : WebLoginLink

    /** A sign-in link with no code, or with one no pairing has: nothing is sent for it. */
    data object Invalid : WebLoginLink

    companion object {
        private val SHARE_HOST = AppUrls.SHARE.substringAfter("://")

        /** The sign-in path, read in any letter case, as the share types are. */
        private const val PATH = "weblogin"

        /**
         * The backend's codes are 43 base64url characters; it takes up to 128 (`CodeRequest`), so a
         * longer one, or one with any other character, could only answer `pairing_not_found`.
         */
        private val CODE = Regex("[A-Za-z0-9_-]{1,128}")

        /** A site as a link names it, lower case: a host name, an IPv4 address or a bracketed IPv6 one, and any port. */
        private val SITE = Regex("""([a-z0-9-]+(\.[a-z0-9-]+)*\.?|\[[0-9a-f.]*:[0-9a-f:.]*])(:[0-9]{1,5})?""")

        /**
         * [text] as scanned, typed or opened as a link, when it is a sign-in link: a link on any site,
         * with `https://`, `http://` or no scheme (no other), whose last path segment is `WEBLOGIN` with an
         * optional `/`, in any letter case, and the code in the fragment, as written. As a class
         * table's share code is read off the share host, only what follows the host counts: the app
         * never loads the link, so its host could take a code nowhere, and every build reads every
         * site's codes, a local web's included. A query a chat app tags a link it passes on with
         * (`?fbclid=…`) is dropped, as for the share links. Null for anything else, a word with no
         * site included, so a stray QR code or word never shows an error. The code keeps its letter
         * case: unlike a class table's, it is base64url.
         */
        fun read(text: String): WebLoginLink? {
            val trimmed = text.trim()
            val address = withoutScheme(trimmed.substringBefore('#').substringBefore('?').lowercase()).removeSuffix("/")
            val site = address.removeSuffix("/$PATH")
            // A web page's link names a site before its path, so another scheme's link or a bare path is none.
            if (site == address || !SITE.matches(site.substringBefore('/'))) return null
            val code = trimmed.substringAfter('#', missingDelimiterValue = "")
            return if (CODE.matches(code)) Code(WebLoginCode(code)) else Invalid
        }

        /** Whether [text] is a link on the share host of any type, as a class table's share code is. */
        fun isShareLink(text: String): Boolean {
            val authority = withoutScheme(text.trim().lowercase()).substringBefore('/').substringBefore('?').substringBefore('#')
            // A port is the digits after the last colon; anything else there (`:443@other`) is no port.
            val colon = authority.lastIndexOf(':')
            val port = if (colon >= 0) authority.substring(colon + 1) else ""
            val host = if (port.isNotEmpty() && port.all { it in '0'..'9' }) authority.substring(0, colon) else authority
            return host == SHARE_HOST
        }

        /** [address], lower case, without the `https://` or `http://` it may start with. */
        private fun withoutScheme(address: String): String =
            listOf("https://", "http://").firstOrNull { address.startsWith(it) }?.let { address.removePrefix(it) } ?: address
    }
}
