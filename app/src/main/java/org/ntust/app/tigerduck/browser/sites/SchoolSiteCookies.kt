package org.ntust.app.tigerduck.browser.sites

import android.webkit.CookieManager
import androidx.webkit.CookieManagerCompat
import androidx.webkit.WebViewFeature
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

/** Deletes only the opening host's cookies; a parent domain's SSO session stays. */
object SchoolSiteCookies {
    /** Whether [forgetEndedSessions] ran to its end in this process; touched under [forgetting] alone. */
    private var forgotEnded = false
    private val forgetting = Mutex()

    /**
     * Before the first page of this run of the app: signs the browser out of the sites whose session
     * ended with the last one ([SchoolSite.signsInAnew]), so that a link to one, or a page of one put
     * back from saved state, signs in again too, as opening one does ([prepare]). A browser made
     * meanwhile waits for it.
     */
    suspend fun forgetEndedSessions() = forgetting.withLock {
        if (forgotEnded) return@withLock
        for (host in BrowserSchoolSites.all.filter { it.signsInAnew }.flatMap { it.hosts }) {
            suspendCoroutine { done -> prepare("https://$host/", sessionCleared = {}, ready = { done.resume(Unit) }) }
        }
        forgotEnded = true
    }

    fun prepare(opening: String, sessionCleared: () -> Unit, ready: () -> Unit) {
        val url = opening.toHttpUrlOrNull()
        if (url == null || !SchoolSiteCookieBudget.appliesTo(opening) ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.GET_COOKIE_INFO)) {
            ready()
            return
        }
        val manager = CookieManager.getInstance()
        val cookies = CookieManagerCompat.getCookieInfo(manager, opening).mapNotNull { Cookie.parse(url, it) }
        val drop = SchoolSiteCookieBudget.cookiesToDrop(cookies, opening)
        if (drop.isEmpty()) {
            ready()
            return
        }
        var left = drop.size
        drop.forEach { cookie ->
            val domain = if (cookie.hostOnly) "" else "; Domain=${cookie.domain}"
            val flags = (if (cookie.secure) "; Secure" else "") + (if (cookie.httpOnly) "; HttpOnly" else "")
            manager.setCookie(opening, "${cookie.name}=; Max-Age=0; Path=${cookie.path}$domain$flags") {
                if (--left == 0) {
                    manager.flush()
                    sessionCleared()
                    ready()
                }
            }
        }
    }
}
