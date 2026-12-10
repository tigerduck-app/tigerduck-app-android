package org.ntust.app.tigerduck.penpal

import org.ntust.app.tigerduck.data.sharing.ClassTableShareCode

/**
 * A pairing link, `HTTPS://SHARE.TIGERDUCK.APP/PENPAL/<code>`, read in every form a share code's
 * link is read ([ClassTableShareCode.sharePath]), as iOS's `PenPalLink`. The code is 26 characters
 * of Crockford's base 32. The link carries the code, a secret for its 10 minutes: never log it.
 */
object PenPalLink {
    /** The backend's code alphabet: `0-9 A-Z` without `I L O U`. */
    const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

    private const val TYPE = "/PENPAL/"
    private const val CODE_LENGTH = 26

    /** A code the backend never issues, for the demo account to show. */
    val DEMO: String = ClassTableShareCode.SHARE_ROOT + TYPE.removePrefix("/") + "0".repeat(CODE_LENGTH)

    /** What follows the type, one trailing `/` dropped; null for anything but a pairing link. */
    private fun rest(text: String): String? =
        ClassTableShareCode.sharePath(text)?.takeIf { it.startsWith(TYPE) }?.removePrefix(TYPE)?.removeSuffix("/")

    /** Whether [text] is a pairing link, its code whole or damaged. */
    fun isOne(text: String): Boolean = rest(text) != null

    /** The code [text] links to, upper-cased; null for anything else, a pairing link whose code is damaged included. */
    fun code(text: String): String? = rest(text)?.takeIf { code -> code.length == CODE_LENGTH && code.all { it in ALPHABET } }
}
