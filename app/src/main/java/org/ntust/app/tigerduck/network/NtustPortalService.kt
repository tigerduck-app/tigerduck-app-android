package org.ntust.app.tigerduck.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import okhttp3.Response
import org.ntust.app.tigerduck.data.cache.PortalLinksCache
import org.ntust.app.tigerduck.data.cache.PortalLinksSnapshot
import org.ntust.app.tigerduck.network.model.PortalLink
import org.ntust.app.tigerduck.shared.account.SignIn
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

sealed class NtustPortalError : Exception() {
    class NotAuthenticated : NtustPortalError()
    class RedirectedToSSO : NtustPortalError()

    /** The portal answered [code], a failure status, in place of its page; [retryAfterMs] is what its `Retry-After` asks (#884). */
    class InvalidResponse(val code: Int? = null, val retryAfterMs: Long? = null) : NtustPortalError()
    class ParseFailed : NtustPortalError()
}

/**
 * Fetches NTUST's own student-portal page ("資訊系統" — Curriculum / Person
 * Info / Campus Life / Financial Support / Activities / Resources), parses it
 * into [PortalLink]s, and keeps the last scrape per account for an instant
 * first paint (see [cachedPortalLinks]). There is no static
 * link list to ship: NTUST's own portal HTML is the only source of truth, so
 * the links are scraped from it live.
 */
@Singleton
class NtustPortalService @Inject constructor(
    private val sessionManager: NtustSessionManager,
    private val ssoLoginService: SsoLoginService,
    private val cache: PortalLinksCache,
) {
    /** The last scrape saved for [studentId], whatever its age — for an instant first paint.
     *  Never touches the network; pair it with [fetchPortalLinks] to revalidate. */
    suspend fun cachedPortalLinks(studentId: String, useEnglish: Boolean): List<PortalLink>? =
        cache.load(langFor(useEnglish), studentId)?.links

    /** Always scrapes NTUST's portal, then saves the result as [studentId]'s snapshot. */
    suspend fun fetchPortalLinks(
        studentId: String,
        password: String,
        useEnglish: Boolean,
        signIn: SignIn,
    ): List<PortalLink> = withContext(Dispatchers.IO) {
        val url = if (useEnglish) PORTAL_URL_EN else PORTAL_URL_ZH

        if (!sessionManager.cookiesValid) {
            val loggedIn = ssoLoginService.ensureServiceLogin(url, studentId, password)
            if (!loggedIn) throw NtustPortalError.NotAuthenticated()
        }

        val html = fetchHtml(url, studentId, password)
        val links = NtustPortalTreeParser.parse(html, url)

        // A 200 that parses to nothing usually means the page was actually
        // the SSO wall in disguise — don't cache an empty portal.
        if (links.isEmpty()) throw NtustPortalError.ParseFailed()

        cache.save(PortalLinksSnapshot(links, Date(), studentId.trim()), langFor(useEnglish), signIn)
        links
    }

    private fun langFor(useEnglish: Boolean) = if (useEnglish) "en" else "zh"

    private suspend fun fetchHtml(url: String, studentId: String, password: String): String {
        val (html, finalHost) = get(url)
        if (!HtmlParser.isSsoHost(finalHost)) return html

        // SSO bounced us — try one silent re-login and retry once.
        val loggedIn = ssoLoginService.ensureServiceLogin(url, studentId, password)
        if (!loggedIn) throw NtustPortalError.NotAuthenticated()

        val (retryHtml, retryHost) = get(url)
        if (HtmlParser.isSsoHost(retryHost)) throw NtustPortalError.RedirectedToSSO()
        return retryHtml
    }

    private fun get(url: String): Pair<String, String> {
        val request = Request.Builder().url(url).get().build()
        return sessionManager.client.newCall(request).execute().use(::pageOf)
    }

    companion object {
        /** The page [response] holds and the host it came from; throws [NtustPortalError.InvalidResponse] for a failure status. */
        internal fun pageOf(response: Response): Pair<String, String> {
            if (!response.isSuccessful) throw NtustPortalError.InvalidResponse(response.code, response.retryAfterMs())
            return response.body.string() to response.request.url.host
        }

        const val PORTAL_HOST = "i.ntust.edu.tw"
        const val PORTAL_URL_ZH = "https://$PORTAL_HOST/student"
        const val PORTAL_URL_EN = "https://$PORTAL_HOST/EN/student"
    }
}
