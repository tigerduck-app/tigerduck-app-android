package org.ntust.app.tigerduck.browser

import android.os.SystemClock
import org.ntust.app.tigerduck.browser.sites.BrowserSchoolSites
import org.ntust.app.tigerduck.browser.sites.SchoolSiteLanguage
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.ntust.app.tigerduck.network.BrowserSiteSession
import org.ntust.app.tigerduck.network.SsoLoginError
import org.ntust.app.tigerduck.util.logSummary

/**
 * The school's sites' sign-in, every `*.ntust.edu.tw` site but Moodle's, which has its own
 * ([MoodleBrowserSignIn]). A site sending the browser to SSO's sign-in page is signed in by the app
 * itself: [run] (`SsoLoginService.signInForBrowser`) signs the site in with the SSO session the app
 * holds, in a run of its own, and the browser gets the cookies the site set for itself, with that
 * SSO session, as on the iPhone: a site may send the browser through SSO again at any time (course
 * selection does on its very next page), which passes by itself only for a browser that holds SSO's
 * session. It puts no password into a page. With no SSO session the run can
 * use, [warm] signs the app in to SSO again by the way of [target]'s site, through the app's own
 * guarded sign-in, whatever the app thinks of its session, and the run goes once more. ssoam's
 * NetIQ page and a site's own password form are never taken over: they show as they are, and the
 * student signs in there. [BrowserSiteSignIn] fills the forms the school sites list, never
 * submitting one.
 *
 * The browser signs a site in by itself only from a page the app opened or a school page
 * ([signsInFrom]); another site sending it to SSO's sign-in page gets the sign-in screen, and the
 * student's Retry. The page shown is what stands for where a navigation came from: a frame on a
 * school page that sends the whole page to SSO is not told apart from the page, which the WebView
 * does not say, and which Chromium lets another site's frame do only on a tap. By itself it signs
 * each site in at most once every [INTERVAL_MS], a failed run included, so a site that does not
 * keep the session ends on the screen rather than loop.
 *
 * Nothing runs while the browser cannot be used ([usable]), and nothing is kept of a run a sign-out
 * or an account change overtook ([generation]) or that took longer than [timeoutMs]. The demo
 * account's run goes out on the session's client and fails at `DemoModeInterceptor`, as with the
 * radio off, so it ends on the screen with nothing signed in.
 */
class SchoolBrowserSignIn(
    private val run: suspend (target: String) -> BrowserSiteSession,
    private val warm: suspend (target: String) -> Boolean,
    private val usable: () -> Boolean,
    private val generation: () -> Int,
    private val writeCookie: (url: String, value: String) -> Unit,
    private val flush: () -> Unit,
    private val timeoutMs: Long = TIMEOUT_MS,
    private val now: () -> Long = SystemClock::elapsedRealtime,
    /** The time a cookie's expiry is told in. */
    private val wallClock: () -> Long = System::currentTimeMillis,
) : BrowserSignIn {

    override val siteName: String = "NTUST"

    /** When each site was last signed in by itself, by host, and for which [generation]. */
    private val lastRuns = mutableMapOf<String, Pair<Long, Int>>()

    /** The site's cookies a sign-in handed the browser, by host, and for which [generation]. */
    private val handed = mutableMapOf<String, Pair<Int, List<Cookie>>>()

    override fun handles(url: String): Boolean = isSchool(url) && !MoodleBrowserSignIn.isMoodle(url)

    /** Never asked without the site's address: see the other [hasSession]. */
    override fun hasSession(cookieHeader: String?): Boolean = false

    /**
     * Whether the browser still holds, as they were, the cookies a sign-in through SSO handed it for
     * [url]'s site: those of them it sends [url], as one for a deeper path stays off a page above it,
     * and one that expired off every page.
     */
    override fun hasSession(url: String, cookieHeader: String?): Boolean {
        val page = url.toHttpUrlOrNull() ?: return false
        val cookies = synchronized(this) { handed[page.host.lowercase()]?.takeIf { it.first == generation() }?.second } ?: return false
        val sent = cookieHeader.orEmpty().split(';').map { it.substringBefore('=').trim() to it.substringAfter('=', "").trim() }.toSet()
        val sentHere = cookies.filter { it.matches(page) && it.expiresAt > wallClock() }
        return sentHere.isNotEmpty() && sentHere.all { it.value.isNotEmpty() && (it.name to it.value) in sent }
    }

    override fun sessionCleared(url: String) {
        val host = hostOf(url) ?: return
        synchronized(this) {
            handed.remove(host)
            lastRuns.remove(host)
        }
    }

    /** A landing page with an SSO button signs in through that entry before it loads. */
    override fun signsInAhead(url: String): Boolean = BrowserSchoolSites.signInLink(url) != null

    override fun signsInFrom(page: String?): Boolean = page == null || isSchool(page)

    override fun isSignInPage(url: String): Boolean = isSsoSignInPage(url) && !isForMoodle(url)

    override fun isReturnPage(url: String): Boolean = handles(url) && !isSso(url)

    override fun isSignInLink(url: String): Boolean = false

    override suspend fun signedInUrl(target: String): String? = null

    override fun maySignInWithoutLink(target: String, byHand: Boolean): Boolean {
        if (!usable() || !isReturnPage(target)) return false
        if (byHand) return true
        val host = hostOf(target) ?: return false
        val (at, forGeneration) = synchronized(this) { lastRuns[host] } ?: return true
        return forGeneration != generation() || now() - at >= INTERVAL_MS
    }

    override suspend fun signInWithoutLink(target: String, byHand: Boolean): Boolean {
        if (!maySignInWithoutLink(target, byHand)) return false
        val host = hostOf(target) ?: return false
        val before = generation()
        synchronized(this) { lastRuns[host] = now() to before }
        val session = try {
            withTimeoutOrNull(timeoutMs) { runWithSession(BrowserSchoolSites.signInLink(target) ?: target) }
                ?: null.also { Log.w(TAG, "a school site's sign-in took longer than $timeoutMs ms") }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "a school site's sign-in failed: ${e.logSummary()}")
            null
        } ?: return false
        if (generation() != before || !usable()) return false
        // The language is the app's to say ([SchoolSiteLanguage]), not what the site answered a sign-in in.
        val cookies = session.cookies.filter { it.name !in SchoolSiteLanguage.NAMES }
        (cookies + session.sso).forEach { writeCookie("https://${it.domain}/", it.forBrowser()) }
        flush()
        if (session.signedIn) synchronized(this) { handed[host] = before to cookies }
        return true
    }

    /** [run], after a sign-in to SSO when the app holds no SSO session the run can use. */
    private suspend fun runWithSession(target: String): BrowserSiteSession = try {
        run(target)
    } catch (_: SsoLoginError.SessionMissing) {
        if (!warm(target)) throw SsoLoginError.SessionMissing()
        run(target)
    }

    /** As the site set it, sent over https alone whatever it said. */
    private fun Cookie.forBrowser(): String = if (secure) toString() else "$this; secure"

    companion object {
        private const val TAG = "SchoolBrowserSignIn"

        /** As long as Moodle's: longer than a site's sign-in takes, shorter than a student waits on a spinner. */
        const val TIMEOUT_MS = 15_000L

        /** How often a site is signed in by itself; Retry signs it in at once. */
        const val INTERVAL_MS = 60_000L

        private const val SCHOOL_DOMAIN = "ntust.edu.tw"
        private val SSO_HOSTS = setOf("ssoam.ntust.edu.tw", "ssoam2.ntust.edu.tw")
        private const val SSO_SIGN_IN_HOST = "ssoam2.ntust.edu.tw"

        /** An https page of the school's: `ntust.edu.tw` or any host under it. */
        fun isSchool(url: String): Boolean {
            val parsed = url.toHttpUrlOrNull() ?: return false
            val host = parsed.host.lowercase()
            return parsed.isHttps && (host == SCHOOL_DOMAIN || host.endsWith(".$SCHOOL_DOMAIN"))
        }

        private fun isSso(url: String): Boolean = hostOf(url) in SSO_HOSTS

        /** ssoam2's sign-in form, where a site that finds no session of its own sends the browser. */
        fun isSsoSignInPage(url: String): Boolean {
            val parsed = url.toHttpUrlOrNull() ?: return false
            return parsed.isHttps && parsed.host.lowercase() == SSO_SIGN_IN_HOST &&
                parsed.encodedPath.lowercase().startsWith("/account/login")
        }

        /** An SSO sign-in that goes on to Moodle, whose own provider signs it in: its ReturnUrl names Moodle's site. */
        private fun isForMoodle(url: String): Boolean {
            val back = url.toHttpUrlOrNull()?.queryParameter("ReturnUrl") ?: return false
            return back.lowercase().contains(org.ntust.app.tigerduck.network.moodle.MoodleSite.host.lowercase())
        }

        private fun hostOf(url: String): String? = url.toHttpUrlOrNull()?.host?.lowercase()
    }
}
