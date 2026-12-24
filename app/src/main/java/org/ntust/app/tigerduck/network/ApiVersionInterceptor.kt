package org.ntust.app.tigerduck.network

import okhttp3.Interceptor
import okhttp3.Response
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.network.backend.ApiBase
import org.ntust.app.tigerduck.network.backend.BackendError

/**
 * Reports every response from our own backend to [ApiVersionGate].
 *
 * An interceptor rather than a check at each call site: the backend is
 * reached from a dozen clients and several dozen `!response.isSuccessful`
 * branches, and a signal this important should not depend on remembering to
 * add it to the next one.
 *
 * The host filter is the whole point. The same [okhttp3.OkHttpClient] is
 * shared with the NTUST, Moodle and library services, and a 410 from the
 * school's servers means a page moved, not that this app is out of date —
 * latching on one of those would tell every user to update for no reason.
 *
 * The base URL is resolved per response rather than captured once, because a
 * debug build can repoint the endpoint at runtime and the comparison has to
 * follow it.
 */
class ApiVersionInterceptor internal constructor(
    // The official backend's base URL, whose retirement by name blocks the app; a self-hosted one's only tells.
    private val official: String? = null,
    // Our backend's base URL as the endpoint setting names it now; null when it cannot be read.
    private val backend: () -> String?,
) : Interceptor {

    constructor(prefs: AppPreferences) : this(resolveAnnouncementEndpoint(null).url, { backendBase(prefs) })

    override fun intercept(chain: Interceptor.Chain): Response {
        // Read before it goes: an answer that comes back after this build's version reached the
        // backend may still judge the build before it (ApiVersionGate.holdsVersionRetirement).
        val sentAt = System.nanoTime()
        val response = chain.proceed(chain.request())
        // Only a 410 can retire the app, so only a 410's body is read for its code, and only a
        // code that retires it latches (BackendError.retiresApp). Peeked, so the caller still
        // reads the whole body.
        if (response.code == 410) {
            // Who answered decides, not the endpoint set by now: a late answer of a self-hosted
            // backend never blocks a student back at the official one, and the official one's
            // retirement is not lost to a move away, though it blocks only once back (RequiredUpdate).
            val url = chain.request().url
            val byOfficial = official != null && ApiBase.serves(official, url)
            val error = BackendError.of(response)
            if (byOfficial && error.code != null || isBackendRequest(backend(), url.toString())) {
                ApiVersionGate.note(error, sentAt, byOfficial)
            }
        }
        return response
    }
}

/** Our backend's base URL as the endpoint setting names it now, without a trailing slash; null when it cannot be read. */
internal fun backendBase(prefs: AppPreferences): String? =
    runCatching { resolveAnnouncementEndpoint(prefs).url.trimEnd('/') }.getOrNull()

/**
 * Whether [requestUrl] goes to our backend at [base]: the base itself, or a path, query or fragment
 * under it, so neither `/v40` under a `/v4` base nor a longer host starting with the base's counts;
 * never with no base to compare.
 */
internal fun isBackendRequest(base: String?, requestUrl: String): Boolean {
    if (base.isNullOrEmpty() || !requestUrl.startsWith(base)) return false
    return requestUrl.length == base.length || requestUrl[base.length] in "/?#"
}
