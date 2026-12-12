package org.ntust.app.tigerduck.network

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dispatcher
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.ntust.app.tigerduck.BuildConfig
import org.ntust.app.tigerduck.auth.session.AccountSession
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.debug.DemoModeInterceptor
import org.ntust.app.tigerduck.network.moodle.MoodleSite
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.shared.tls.PinnedTls
import org.ntust.app.tigerduck.shared.tls.pinnedClientBuilder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class NtustSessionManager @Inject constructor(
    private val prefs: AppPreferences,
    private val demoMode: DemoModeInterceptor,
    /** The app's pinned trust; null only in tests, for the platform's. */
    tls: PinnedTls? = null,
    /**
     * The school's session, which the login stamp is written under and each call is marked
     * with. The default is one of its own, for tests that are not about it.
     */
    private val session: AccountSession = AccountSession(SignInSeries(), CoroutineScope(SupervisorJob())),
) {
    private val cookieStore = ConcurrentHashMap<String, CopyOnWriteArrayList<Cookie>>()

    init {
        // The jar is in-memory, so on every process start it is empty and any
        // persisted timestamp describes a session that no longer exists. Drop
        // it, so loginTimestampMs / cookieExpiryMs cannot report an expiry for
        // cookies nobody holds.
        //
        // Losing the session on restart is by design — these are short-lived
        // SSO cookies and AuthService.ensureAuthenticated() rebuilds them from
        // stored credentials on demand. It is NOT a signal that the user is
        // signed out: that is AuthService.authState, which is durable.
        if (prefs.school.ssoLoginTimestamp.get() > 0L) {
            prefs.clearSsoTimestamp()
        }
    }

    private val cookieJar = object : CookieJar {
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            val host = url.host
            // computeIfAbsent is atomic on ConcurrentHashMap; getOrPut isn't,
            // so two concurrent callers could each create their own list and
            // lock on different instances for the same host.
            val hostCookies = cookieStore.computeIfAbsent(host) { CopyOnWriteArrayList() }
            synchronized(hostCookies) {
                hostCookies.removeAll { existing -> cookies.any { it.name == existing.name } }
                hostCookies.addAll(cookies)
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> =
            cookieStore[url.host]?.toList() ?: emptyList()
    }

    // Default OkHttp caps parallelism at 5 requests per host, which
    // serialized the tail of lookupCourse (typical 7–10 enrolled courses)
    // and get_submission_status fan-outs on first load. Raise the ceiling so
    // all concurrent course/assignment calls fire at once.
    private val sharedDispatcher = Dispatcher().apply {
        maxRequests = 64
        maxRequestsPerHost = 20
    }

    private val accountGuard = AccountSessionGuard(session)

    val client: OkHttpClient = pinnedClientBuilder(tls)
        // Ahead of the pin-mismatch retry, so a call tried again keeps the account it started
        // under, and one the student signed out of meanwhile is refused.
        .apply { interceptors().add(0, accountGuard.markCall) }
        // Before the UA/Accept rewriting below: a demo session has no reason
        // to dress up a request it is about to refuse.
        .addInterceptor(demoMode)
        .addNetworkInterceptor(accountGuard.guardExchange)
        .cookieJar(cookieJar)
        .dispatcher(sharedDispatcher)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .addInterceptor { chain ->
            val req = chain.request()
            // Pose as the Moodle Mobile App for any request to Moodle's
            // host (MoodleSite.takesMoodleAppAgent: any host ending in NTUST's,
            // a local site's own) — the NTUST edge (Citrix NetScaler) serves an
            // anti-bot JS challenge page to generic Android/Chrome UAs
            // when hitting /my/ directly, which breaks our sesskey scrape.
            // The Moodle app UA is on the allow-list and gets through.
            val ua = if (MoodleSite.takesMoodleAppAgent(req.url.host)) {
                MOODLE_MOBILE_UA
            } else {
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
            }
            // Respect caller-set Accept. querycourse.ntust.edu.tw does strict
            // content negotiation on Accept and returns HTTP 500 with an XML
            // error body when the header prefers text/html over JSON, which
            // silently broke lookupCourse/searchCourses after we retired the
            // plain OkHttpClient that had no Accept header at all.
            val acceptHeader = req.header("Accept")
                ?: "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"
            val request = req.newBuilder()
                .header("User-Agent", ua)
                .header("Accept", acceptHeader)
                .header("Accept-Language", "zh-TW,zh;q=0.9,en-US;q=0.8,en;q=0.7")
                .build()
            chain.proceed(request)
        }
        .build()

    companion object {
        private const val COOKIE_TTL_MS = 3600_000L // 1 hour

        /** The Moodle Mobile app's user agent, which Moodle's requests and the OIDC walk go as. */
        const val MOODLE_MOBILE_UA =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 18_7 like Mac OS X) " +
                "AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148 " +
                "MoodleMobile 5.1.1 (51100)"

        private val SENSITIVE_PARAM_REGEX =
            Regex("""\b(wstoken|passport|token|code|state|password|Password)=([^&\s"]+)""")

        fun redactSensitive(message: String): String =
            SENSITIVE_PARAM_REGEX.replace(message) { m -> "${m.groupValues[1]}=***" }
    }

    /**
     * Whether a network call to NTUST can go out right now. Short-lived and
     * process-local by nature — see the [init] note. Ask
     * `AuthService.authState` instead for "is the user signed in".
     */
    val cookiesValid: Boolean
        get() {
            val ts = prefs.school.ssoLoginTimestamp.get()
            return ts > 0L && System.currentTimeMillis() - ts < COOKIE_TTL_MS && cookieStore.isNotEmpty()
        }

    val loginTimestampMs: Long get() = prefs.school.ssoLoginTimestamp.get()

    val cookieExpiryMs: Long get() = prefs.school.ssoLoginTimestamp.get() + COOKIE_TTL_MS

    @OptIn(StartsAccountWork::class)
    fun markLoginSuccess() {
        prefs.school.ssoLoginTimestamp.set(System.currentTimeMillis(), session.current)
    }

    /**
     * Sign-out: drops the session. The sign-in ended before this, and that keeps every request
     * still running for the departing account out of the next one's; see [AccountSessionGuard].
     */
    fun signOut() = invalidateSession()

    /**
     * Drops one service's cookies and keeps the SSO session, so the next request to [host] signs
     * in to it again through the bridge without resubmitting the credentials.
     */
    fun dropCookies(host: String) {
        cookieStore.remove(host)
    }

    fun invalidateSession() {
        // Clear the timestamp first so a concurrent cookiesValid read can't
        // observe ts > 0 AND cookies present after the clear. Reordering this
        // produces a tear where logout races with a refresh and cookiesValid
        // returns true while the session is being torn down.
        prefs.clearSsoTimestamp()
        cookieStore.clear()
    }
}
