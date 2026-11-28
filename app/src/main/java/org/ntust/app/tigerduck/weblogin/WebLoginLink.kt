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

/** A TigerDuck Web sign-in link, `https://share.tigerduck.app/WEBLOGIN#<code>`, as read. */
sealed interface WebLoginLink {
    data class Code(val code: WebLoginCode) : WebLoginLink

    /** A sign-in link with no code, or with one no pairing has: nothing is sent for it. */
    data object Invalid : WebLoginLink

    companion object {
        private val SHARE_HOST = AppUrls.SHARE.substringAfter("://")

        /** The share type, read in any letter case, as the other share types are. */
        private const val TYPE = "weblogin"

        /**
         * The backend's codes are 43 base64url characters; it takes up to 128 (`CodeRequest`), so a
         * longer one, or one with any other character, could only answer `pairing_not_found`.
         */
        private val CODE = Regex("[A-Za-z0-9_-]{1,128}")

        /**
         * [text] as scanned, typed or opened as a link, when it is a sign-in link: the share host
         * with `https://`, `http://` or no scheme, then `/WEBLOGIN` and an optional `/`, the host and
         * the type in any letter case, and the code in the fragment, as written. A query a chat app
         * tags a link it passes on with (`?fbclid=…`) is dropped, as for the other share links. Null
         * for anything else, another share type included. The code keeps its letter case: unlike a
         * class table's, it is base64url.
         */
        fun read(text: String): WebLoginLink? {
            val trimmed = text.trim()
            val path = withoutScheme(trimmed.substringBefore('#').substringBefore('?').lowercase())
            if (path.removeSuffix("/") != "$SHARE_HOST/$TYPE") return null
            val code = trimmed.substringAfter('#', missingDelimiterValue = "")
            return if (CODE.matches(code)) Code(WebLoginCode(code)) else Invalid
        }

        /** Whether [text] is a link on the share host of any type, as a class table's share code is. */
        fun isShareLink(text: String): Boolean {
            val path = withoutScheme(text.trim().lowercase())
            return path == SHARE_HOST || path.startsWith("$SHARE_HOST/")
        }

        /** [address], lower case, without the `https://` or `http://` it may start with. */
        private fun withoutScheme(address: String): String =
            listOf("https://", "http://").firstOrNull { address.startsWith(it) }?.let { address.removePrefix(it) } ?: address
    }
}
