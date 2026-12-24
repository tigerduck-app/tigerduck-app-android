package org.ntust.app.tigerduck.data.preferences

import android.content.SharedPreferences
import android.util.Log
import okhttp3.Cookie
import okhttp3.HttpUrl
import org.ntust.app.tigerduck.network.SSO_SITE
import org.ntust.app.tigerduck.network.isSignInHost
import org.ntust.app.tigerduck.util.logSummary

/**
 * The cookie by which the school's SSO knows this phone, `__Host-sso_device`, in the encrypted
 * credential store. A sign-in without it is one from a new device to the school, which mails the
 * student a warning (tigerduck-app-android#994). It names the phone and no account, so it outlives
 * the session and every sign-out, and only the full reset takes it ([CredentialManager.clearAll]).
 *
 * It comes from ssoam2's own answer over HTTPS and goes to that host alone, and it is kept only as
 * a browser would keep a `__Host-` cookie: `Secure`, `Path=/` and no `Domain`. The school's newest
 * word on it wins: one lock covers the load, each answer and its write, so a slow first load never
 * puts an old value over a newer one, and the writes land in the order the answers came.
 *
 * This is its one home. Its value is never logged. A store that fails costs only what it keeps:
 * the cookie then lasts as long as the app runs. The first [forRequest] reads the disk, so both
 * are for a background thread, as OkHttp's calls are.
 */
class SsoDeviceCookiePrefs internal constructor(
    private val prefs: SharedPreferences,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private var held: Cookie? = null

    /** Whether [held] is the newest word on the cookie; till then the store has yet to be read. */
    private var known = false

    /** The cookie a request to [url] carries, or null. */
    @Synchronized
    fun forRequest(url: HttpUrl): Cookie? {
        if (!isSignInHost(url)) return null
        if (!known) load()
        if (held?.isLive() == false) keep(null)
        return held
    }

    /** Takes up what [url]'s answer says of the cookie, a new value or its deletion; [cookies] may hold others, left alone. */
    @Synchronized
    fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (!isSignInHost(url)) return
        for (cookie in cookies) if (cookie.isKeepable()) keep(cookie.takeIf { it.isLive() })
    }

    @Synchronized
    fun forget() = keep(null)

    private fun load() {
        val stored = try {
            prefs.getString(KEY_COOKIE, null)
        } catch (e: Exception) {
            // Not known yet, so the next request asks again.
            Log.w(TAG, "SSO device cookie unreadable: ${e.logSummary()}")
            return
        }
        held = stored?.let { Cookie.parse(SSO_SITE, it) }?.takeIf { it.isKeepable() }
        known = true
    }

    private fun keep(cookie: Cookie?) {
        held = cookie
        known = true
        try {
            // As the school's header has it, so a cookie read back is checked like one it sends. One
            // with no lifetime is a browser's for one run, and takes the stored one's place.
            val lasting = cookie?.takeIf { it.persistent }?.toString()
            // Removed rather than put as null, which the encrypted store would keep as a value.
            val edit = prefs.edit()
            if (lasting == null) edit.remove(KEY_COOKIE) else edit.putString(KEY_COOKIE, lasting)
            edit.apply()
        } catch (e: Exception) {
            Log.w(TAG, "SSO device cookie not stored: ${e.logSummary()}")
        }
    }

    private fun Cookie.isLive(): Boolean = expiresAt > now()

    /** Named and scoped as the prefix demands, on ssoam2 alone; a browser refuses any other. */
    private fun Cookie.isKeepable(): Boolean =
        name == NAME && secure && hostOnly && path == "/" && domain == SSO_SITE.host

    companion object {
        /** Exactly as the school names it. */
        const val NAME = "__Host-sso_device"
        internal const val KEY_COOKIE = "sso_device_cookie"
        private const val TAG = "SsoDeviceCookiePrefs"
    }
}
