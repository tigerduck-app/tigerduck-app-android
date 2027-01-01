package org.ntust.app.tigerduck.browser

import kotlinx.coroutines.test.runTest
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.browser.sites.BrowserSchoolSites
import org.ntust.app.tigerduck.browser.sites.SchoolSiteLanguage

/** The school's sites follow the app's language (#1039), as iOS `BrowserSchoolSitesTests`. */
class SchoolSiteLanguageTest {
    /** A browser's cookies, kept as its store keeps them: one of each name, domain and path. */
    private val kept = mutableListOf<Cookie>()
    private val language = SchoolSiteLanguage(
        cookiesOf = { url -> kept.filter { it.matches(url.toHttpUrl()) } },
        set = { url, line, done ->
            val cookie = cookie(url, line)
            kept.removeAll { it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path && it.hostOnly == cookie.hostOnly }
            if (cookie.expiresAt > System.currentTimeMillis()) kept += cookie
            done()
        },
    )

    private fun visit(url: String, line: String) {
        kept += cookie(url, line)
    }

    /** [line] as `Cookie.parse` reads it, which for a `Domain` wants the public suffix list a unit test has not. */
    private fun cookie(url: String, line: String): Cookie {
        val parts = line.split("; ")
        fun value(name: String) = parts.firstOrNull { it.startsWith("$name=") }?.substringAfter('=')
        return Cookie.Builder().name(parts[0].substringBefore('=')).value(parts[0].substringAfter('=')).path(value("Path")!!).apply {
            value("Domain")?.let(::domain) ?: hostOnlyDomain(url.toHttpUrl().host)
            expiresAt(if (value("Max-Age") == "0") 0 else Long.MAX_VALUE)
        }.build()
    }

    /** What the page at [url] is told of the language. */
    private fun sent(url: String) = kept.filter { it.matches(url.toHttpUrl()) }.map { "${it.name}=${it.value}" }.toSet()

    @Test
    fun `in English each site is sent the cookie its own menu sets`() = runTest {
        language.apply(english = true)
        for (host in listOf("courseselection", "sa", "sa02", "stuinfosys")) {
            assertEquals(host, setOf("ntustLan=en-US", "_culture=en-US"), sent("https://$host.ntust.edu.tw/any/page"))
        }
        assertEquals(setOf("ntustLan=en-US"), sent("https://cour01.ntust.edu.tw/"))
        assertEquals(emptySet<String>(), sent("https://example.com/"))
    }

    @Test
    fun `a site's own choice gives way, whatever its domain, and a session stays`() = runTest {
        visit("https://sa02.ntust.edu.tw/", "_culture=zh-TW; Path=/; HttpOnly")
        visit("https://stuinfosys.ntust.edu.tw/", "_culture=zh-TW; Domain=stuinfosys.ntust.edu.tw; Path=/")
        visit("https://sa02.ntust.edu.tw/", "ASP.NET_SessionId=s; Path=/")
        language.apply(english = true)
        assertEquals(setOf("ntustLan=en-US", "_culture=en-US", "ASP.NET_SessionId=s"), sent("https://sa02.ntust.edu.tw/"))
        assertEquals(setOf("ntustLan=en-US", "_culture=en-US"), sent("https://stuinfosys.ntust.edu.tw/"))
    }

    @Test
    fun `back in Chinese the app's own are taken back on a WebView that can't say what it holds`() = runTest {
        language.apply(english = true)
        SchoolSiteLanguage({ emptyList() }, { url, line, done ->
            val cookie = cookie(url, line)
            if (cookie.expiresAt <= System.currentTimeMillis()) kept.removeAll { it.name == cookie.name && it.domain == cookie.domain }
            done()
        }).apply(english = false)
        assertTrue(kept.toString(), kept.isEmpty())
    }

    @Test
    fun `back in Chinese no site is sent a language`() = runTest {
        language.apply(english = true)
        language.apply(english = false)
        assertTrue(kept.toString(), kept.isEmpty())
    }

    @Test
    fun `the research ethics course opens through the page of its language, its front page alone`() {
        val front = "https://ae.cge.ntust.edu.tw/"
        assertEquals("https://ae.cge.ntust.edu.tw/language/en", BrowserSchoolSites.inLanguage(front, english = true))
        assertEquals("https://ae.cge.ntust.edu.tw/language/zh-TW", BrowserSchoolSites.inLanguage("https://ae.cge.ntust.edu.tw", english = false))
        assertEquals("as Information System links it", "https://ae.cge.ntust.edu.tw/language/en", BrowserSchoolSites.inLanguage(front + "index.php?lang=en", english = true))
        for (other in listOf("https://ae.cge.ntust.edu.tw/?return=1", "https://ae.cge.ntust.edu.tw/course/1", "http://ae.cge.ntust.edu.tw/", "https://sa.ntust.edu.tw/", "no url")) {
            assertEquals(other, BrowserSchoolSites.inLanguage(other, english = true))
        }
    }
}
