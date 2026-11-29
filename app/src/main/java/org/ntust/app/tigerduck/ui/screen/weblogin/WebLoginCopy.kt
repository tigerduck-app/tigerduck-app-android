package org.ntust.app.tigerduck.ui.screen.weblogin

/**
 * Every user-visible text of the TigerDuck Web sign-in, in English only, for Sam's first real
 * sign-in test of the prototype (2026-11-29). These move to app-translation keys, with their
 * translations, before this merges: nothing else in the app writes its text in code.
 */
internal object WebLoginCopy {
    const val SETTINGS_ROW = "Sign in to TigerDuck Web"
    const val SCANNER_TITLE = "Sign in to TigerDuck Web"
    const val SCANNER_HINT = "Scan the QR code shown on TigerDuck Web in your browser."
    const val NOT_WEB_LOGIN_CODE = "This isn't a TigerDuck Web sign-in code."
    const val OK = "OK"

    const val TITLE = "Sign in to TigerDuck Web?"
    const val NUMBER_HINT = "Approve only if this number matches the one in your browser."
    const val DEVICE = "Device"
    const val IP_ADDRESS = "IP address"
    const val PLACE = "Location"
    const val REQUESTED = "Requested"
    const val EXPIRES_IN = "Expires in"
    const val UNKNOWN_BROWSER = "Unknown browser"
    const val UNKNOWN = "Unknown"
    const val LOCATION_UNKNOWN = "Location unknown"

    /** Taiwan's name, never the device's own: some phones sold in China rename it in their locale data. */
    const val TAIWAN = "Taiwan"

    /** Hong Kong's and Macau's short names: the locale data's are "Hong Kong SAR China" and its like. */
    const val HONG_KONG = "Hong Kong"
    const val MACAU = "Macau"
    const val WARNING =
        "Only approve a sign-in you started yourself, on a computer in front of you. Never approve a code someone sent you."
    const val APPROVE = "Approve"
    const val DENY = "Deny"
    const val LOADING = "Checking the sign-in…"
    const val NEWER_REQUEST_WAITING = "Another sign-in request came in. It opens when you close this one."

    const val APPROVED = "Signed in. Go back to your browser."
    const val DENIED = "Sign-in denied."
    const val EXPIRED = "This sign-in has expired. Reload TigerDuck Web for a new code."
    const val USED = "This sign-in code has already been used."
    const val CANCELLED = "The browser stopped this sign-in. Reload TigerDuck Web for a new code."
    const val ALREADY_DENIED = "This sign-in was denied."
    const val NOT_FOUND = "This sign-in code wasn't found. Scan the code in your browser again."
    const val INVALID_CODE = "This link holds no sign-in code. Scan the code in your browser again."
    const val RATE_LIMITED = "Too many tries. Wait a minute, then try again."
    const val NO_NETWORK = "No connection. Check your network and try again."
    const val FAILED = "Something went wrong. Try again."
    const val NOT_SIGNED_IN = "Sign in to TigerSync on this phone to approve a TigerDuck Web sign-in."
    const val DEMO = "Signing in to TigerDuck Web isn't available in the demo."

    const val TRY_AGAIN = "Try again"
    const val SCAN_AGAIN = "Scan again"
    const val TIGERSYNC_SETTINGS = "TigerSync settings"
    const val DONE = "Done"
    const val CLOSE = "Close"

    /** "Chrome on macOS". */
    fun browserOn(browser: String, os: String) = "$browser on $os"

    /** What TalkBack reads for the map. */
    fun mapOf(place: String) = "Map: $place"
}
