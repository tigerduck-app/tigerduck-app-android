package org.ntust.app.tigerduck.network

import okhttp3.Cookie
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.debug.DebugFixtureStore
import org.ntust.app.tigerduck.debug.DemoModeInterceptor
import org.ntust.app.tigerduck.util.JvmContext

/**
 * The course evaluation is read in English by a cookie of its own path, and every other school page
 * stays Chinese (tigerduck-app-android#926), as the iPhone's `SchoolLanguageCookieTests`.
 */
class NtustLanguageCookiesTest {

    private val context = JvmContext()
    private val manager = NtustSessionManager(AppPreferences(context), DemoModeInterceptor(DebugFixtureStore(context)))
    private val jar = manager.client.cookieJar
    private val service = "https://stuinfosys.ntust.edu.tw/JudgeCourseServ/".toHttpUrl()
    private val list = "https://stuinfosys.ntust.edu.tw/JudgeCourseServ/JudgeCourse/ListJudge".toHttpUrl()
    private val score = "https://stuinfosys.ntust.edu.tw/StuScoreQueryServ/StuScoreQuery/DisplayAll".toHttpUrl()

    /** The cookie a school page sets for every NTUST host, as its response from [from] sets it. */
    private fun siteWide(value: String, from: HttpUrl = score) {
        jar.saveFromResponse(from, listOf(Cookie.Builder().name("ntustLan").value(value).domain("ntust.edu.tw").path("/").build()))
    }

    private fun languages(url: HttpUrl) = jar.loadForRequest(url).filter { it.name == "ntustLan" }.map { it.value }

    @Test
    fun `English goes to the service alone and Chinese takes no cookie`() {
        siteWide("zh-TW")
        manager.useLanguage(english = true, service = service)
        assertEquals(listOf("en-US"), languages(list))
        assertEquals(listOf("en-US"), languages(service))
        assertTrue(languages(score).isEmpty())

        manager.useLanguage(english = false, service = service)
        assertTrue(languages(list).isEmpty())
    }

    @Test
    fun `only a Chinese site-wide cookie stays`() {
        siteWide("en-US")
        manager.keepSitesChinese()
        assertTrue(languages(score).isEmpty())

        siteWide("zh-TW")
        manager.keepSitesChinese()
        manager.useLanguage(english = false, service = service)
        assertEquals(listOf("zh-TW"), languages(score))
    }

    @Test
    fun `an English cookie the school sets is never kept, site-wide or for a page of its own`() {
        siteWide("en-US", from = list)
        val pageOwn = Cookie.Builder().name("ntustLan").value("en-US").hostOnlyDomain(list.host).path("/JudgeCourseServ").build()
        jar.saveFromResponse(list, listOf(pageOwn))
        jar.saveFromResponse(score, listOf(Cookie.Builder().name("ntustLan").value("en-US").hostOnlyDomain(score.host).path("/").build()))
        assertTrue(languages(score).isEmpty())
        assertTrue(languages(list).isEmpty())
    }

    @Test
    fun `a transcript read beside an English evaluation read goes in Chinese, and the evaluation in English alone`() {
        manager.useLanguage(english = true, service = service)
        // The evaluation's English answer sets the site-wide cookie, before the read's own cleanup runs.
        siteWide("en-US", from = list)
        assertTrue(languages(score).none { it != "zh-TW" })
        // The transcript's answer, asked with no language, sets the site-wide Chinese one.
        siteWide("zh-TW", from = score)
        assertEquals(listOf("zh-TW"), languages(score))
        assertEquals(listOf("en-US"), languages(list))
        // A school cookie in the app's own slot does not take its place.
        jar.saveFromResponse(list, listOf(Cookie.Builder().name("ntustLan").value("zh-TW").hostOnlyDomain(list.host).path("/JudgeCourseServ").build()))
        assertEquals(listOf("en-US"), languages(list))
        manager.useLanguage(english = false, service = service)
        assertTrue(languages(list).none { it != "zh-TW" })
    }

    @Test
    fun `only the evaluation's own path is read in English, whatever another service asks`() {
        manager.useLanguage(english = true, service = "https://stuinfosys.ntust.edu.tw/StuScoreQueryServ/".toHttpUrl())
        assertTrue(languages(score).isEmpty())
    }

    @Test
    fun `other cookies are sent and replaced as before`() {
        val session = { value: String -> Cookie.Builder().name("ASP.NET_SessionId").value(value).domain(list.host).path("/JudgeCourseServ").build() }
        jar.saveFromResponse(list, listOf(session("a")))
        jar.saveFromResponse(score, listOf(session("b")))
        assertEquals(listOf("b"), jar.loadForRequest(score).map { it.value })
    }
}
