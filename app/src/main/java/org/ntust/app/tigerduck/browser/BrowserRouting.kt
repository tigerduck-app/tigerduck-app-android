package org.ntust.app.tigerduck.browser

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.ntust.app.tigerduck.network.moodle.MoodleSite as MoodleAddress
import org.ntust.app.tigerduck.browser.sites.BrowserSchoolSites
import org.ntust.app.tigerduck.browser.sites.MoodleSite

/** What a page inside the TigerDuck browser asks to go to, and what the browser does. */
sealed interface NavigationDecision {
    /** Loads inside. */
    data object Load : NavigationDecision

    /** Off the allowlist: asks, then hands it to the phone's browser. */
    data class OpenOutside(val url: String) : NavigationDecision

    /** A `mailto:` link the student tapped: the mail app's, as anywhere else in the app. */
    data class HandOff(val url: String) : NavigationDecision

    /** A scheme no page should hand anyone (`intent:`, `file:`, `javascript:`…): nothing happens. */
    data object Refuse : NavigationDecision
}

object BrowserRouting {
    /**
     * What the browser does with a page's main-frame navigation to [url]:
     * load it when the allowlist lets it in, ask before sending any other web
     * page outside, hand a mail link the student [tapped] to the mail app, and refuse the rest:
     * a script's never opens Mail, as on the iPhone. A page's own `about:blank` stays; an empty
     * window it opens loads nothing ([BrowserPageScripts.EMPTY_WINDOW]). Moodle's logout is refused
     * ([isMoodleLogout]), as are the school sites' ([isSchoolLogout]), but where the allowlist lets
     * them go ([BrowserAllowlist.refusesLogouts]).
     */
    fun navigation(url: String, allowlist: BrowserAllowlist, tapped: Boolean = false): NavigationDecision = when (scheme(url)) {
        "https", "http" -> when {
            isRefusedLogout(url, allowlist) -> NavigationDecision.Refuse
            allowlist.allows(url) -> NavigationDecision.Load
            else -> NavigationDecision.OpenOutside(url)
        }
        "about" -> if (url.equals("about:blank", ignoreCase = true)) NavigationDecision.Load else NavigationDecision.Refuse
        "mailto" -> if (tapped) NavigationDecision.HandOff(url) else NavigationDecision.Refuse
        else -> NavigationDecision.Refuse
    }

    /**
     * Whether a request the WebView is about to send must not go: a main-frame
     * one the allowlist does not let in. A form's POST is never put to
     * `shouldOverrideUrlLoading`, so this is the check that stops it before
     * the form reaches another site. Moodle's logout never goes, whoever asks for it: a frame or a
     * script ends the session as surely as the page.
     *
     * What no WebView callback sees is where a server redirects a frame or a script's request:
     * only its first address comes here. Sent to the logout that way, by a page of Moodle's own that
     * knows the session's key (`sesskey`, which the logout asks for), the session would end; the
     * browser then signs in again as for any session Moodle ends.
     */
    fun blocksRequest(url: String, isForMainFrame: Boolean, allowlist: BrowserAllowlist): Boolean =
        isRefusedLogout(url, allowlist) || isForMainFrame && navigation(url, allowlist) != NavigationDecision.Load

    /** Whether [url] is a logout the browser [allowlist] restricts refuses: one that would end a session of the app's. */
    fun isRefusedLogout(url: String, allowlist: BrowserAllowlist): Boolean = allowlist.refusesLogouts && isLogout(url)

    /** Whether [url] signs the student out of a school site, by its site's own rules or the school-wide ones. */
    fun isLogout(url: String): Boolean = BrowserSchoolSites.isLogout(url) || isSchoolLogout(url)

    /**
     * Whether [url] ends Moodle's session: its logout page, `/login/logout.php`, and auth_oidc's
     * `/auth/oidc/logout.php`, which the school's SSO calls to end a session by its ID. As the
     * server reads the address: any scheme, port or query, the host's case and trailing dot,
     * percent-encoding, doubled slashes and dot segments, and anything after the script's name,
     * which PHP runs all the same. The session is TigerDuck's to end, at its own sign-out.
     */
    /**
     * Whether [url] signs the student out of a school site, on `ntust.edu.tw` or a host under it but
     * Moodle's, whose logout is [isMoodleLogout]'s, page by page: a path segment a server routes as
     * a logout, logoff or signout ([routeName]: `Logout.aspx`, `LogOff`, `AGLogout`, `sign-out`,
     * `logout;jsessionid=…`), SSO's `endsession`, or an action the query names so
     * (`?action=logout`). Read as the server reads it, as [isMoodleLogout] is. A document named so
     * (`logout.pdf`) is no logout. Each site's session is TigerDuck's to end, at its own sign-out:
     * a logout inside the browser could end the SSO session or leave the student at a sign-in page.
     *
     * What no WebView callback sees goes unchecked, as for Moodle's: where a server redirects a
     * frame's or a script's request, and what a form or a script sends in a body.
     */
    fun isSchoolLogout(url: String): Boolean {
        val parsed = url.toHttpUrlOrNull() ?: return false
        val host = parsed.host.trimEnd('.').lowercase()
        if (!isSchoolHost(host)) return false
        if (MoodleAddress.isHost(host)) return false
        val routed = parsed.pathSegments.map(::routeName)
        if (routed.any { it == END_SESSION || it.isNotEmpty() && SCHOOL_LOGOUT_WORDS.any(it::endsWith) }) return true
        return parsed.queryParameterNames.any { name ->
            name.lowercase() in ACTION_PARAMETERS && parsed.queryParameterValues(name).any { letters(it.orEmpty()) in SCHOOL_LOGOUT_WORDS }
        }
    }

    /** Whether [host], lower case and with no trailing dot, is the school's: `ntust.edu.tw` or one under it. */
    internal fun isSchoolHost(host: String): Boolean = host == SCHOOL_DOMAIN || host.endsWith(".$SCHOOL_DOMAIN")

    /**
     * What a server routes [segment] by, lowercased, letters only: its path parameters left out
     * (`;jsessionid=…`) and a script's extension ([SCRIPT_EXTENSIONS]). A file of any other type is
     * a document, not a route: empty.
     */
    private fun routeName(segment: String): String {
        val path = segment.substringBefore(';')
        val dot = path.lastIndexOf('.')
        if (dot > 0 && path.substring(dot + 1).lowercase() !in SCRIPT_EXTENSIONS) return ""
        return letters(if (dot > 0) path.substring(0, dot) else path)
    }

    private fun letters(text: String): String = text.lowercase().filter(Char::isLetter)

    private const val SCHOOL_DOMAIN = "ntust.edu.tw"
    private const val END_SESSION = "endsession"

    /** What a school logout's route ends in, letters only; [BrowserPageScripts.HIDE_SCHOOL_LOGOUT] goes by these too. */
    internal val SCHOOL_LOGOUT_WORDS = listOf("logout", "logoff", "signout")

    /** The extensions of the pages a server runs, which name a route rather than a document. */
    internal val SCRIPT_EXTENSIONS = listOf("aspx", "asp", "ashx", "php", "jsp", "jspx", "do", "action", "cgi", "pl", "cfm", "html", "htm", "shtml")

    /** The query parameters sites name an action by. */
    internal val ACTION_PARAMETERS = listOf("action", "act", "op", "cmd", "do", "mode", "method", "task", "func")

    fun isMoodleLogout(url: String): Boolean = MoodleSite.isLogout(url)

    private fun scheme(url: String): String? = url.substringBefore(':', "").takeIf { it.isNotEmpty() }?.lowercase()
}
