package org.ntust.app.tigerduck.browser.sites

import android.webkit.CookieManager
import androidx.webkit.CookieManagerCompat
import androidx.webkit.WebViewFeature
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

/**
 * The school's sites in the app's language (#1039), as iOS `BrowserSchoolSites.englishCookies`. None
 * reads `Accept-Language`: each is Chinese but for a cookie its own language menu sets, which the
 * browser sets for it, or for a page of its own ([SchoolSite.inLanguage]). The app's own readers of
 * these sites have another cookie jar and keep getting the Chinese pages they parse.
 *
 * [cookiesOf] gives the cookies an address is sent, [set] takes a `Set-Cookie` line for one and then
 * calls its last argument.
 */
class SchoolSiteLanguage(
    private val cookiesOf: (url: String) -> List<Cookie>,
    private val set: (url: String, cookie: String, done: () -> Unit) -> Unit,
) {
    /** Has every site open in English, or in Chinese again. */
    suspend fun apply(english: Boolean) {
        addresses.forEach { (url, names) ->
            // First the ones there: a site's own may be for another domain than the one set here.
            cookiesOf(url).filter { it.name in names }.forEach { put(url, SchoolSiteCookies.deletion(it)) }
        }
        // The ones set here go by name, as an old WebView can't say which it holds.
        val rest = "Path=/; Secure" + if (english) "" else "; Max-Age=0"
        put(EVERY_SITE, "$NTUST_LANGUAGE=$ENGLISH; Domain=ntust.edu.tw; $rest")
        cultureHosts.forEach { put("https://$it/", "$CULTURE=$ENGLISH; $rest") }
    }

    private suspend fun put(url: String, cookie: String) = suspendCoroutine { done -> set(url, cookie) { done.resume(Unit) } }

    companion object {
        /** The language cookie of a site's own host ([SchoolSite.hasCultureCookie]). */
        const val CULTURE = "_culture"

        /** The course evaluation and grade systems', on the school's whole domain. */
        private const val NTUST_LANGUAGE = "ntustLan"
        private const val ENGLISH = "en-US"
        private const val EVERY_SITE = "https://www.ntust.edu.tw/"

        /** Every language cookie: what a sign-in brings back of them is not the student's choice. */
        val NAMES = setOf(CULTURE, NTUST_LANGUAGE)

        private val cultureHosts = BrowserSchoolSites.all.filter { it.hasCultureCookie }.flatMap { it.hosts }

        private val addresses: Map<String, Set<String>> =
            mapOf(EVERY_SITE to setOf(NTUST_LANGUAGE)) + cultureHosts.associate { "https://$it/" to setOf(CULTURE, NTUST_LANGUAGE) }

        /** Over the browser's signed-in cookies. */
        val browser = SchoolSiteLanguage(
            cookiesOf = { url ->
                val address = url.toHttpUrlOrNull()
                if (address == null || !WebViewFeature.isFeatureSupported(WebViewFeature.GET_COOKIE_INFO)) emptyList()
                else CookieManagerCompat.getCookieInfo(CookieManager.getInstance(), url).mapNotNull { Cookie.parse(address, it) }
            },
            set = { url, cookie, done -> CookieManager.getInstance().setCookie(url, cookie) { done() } },
        )
    }
}
