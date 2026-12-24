package org.ntust.app.tigerduck.network.moodle

import okhttp3.FormBody
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MoodleFileUrlsTest {

    private val file = "https://moodle2.ntust.edu.tw/webservice/pluginfile.php/12/mod_forum/attachment/34/Week%201.pdf?forcedownload=1"

    private fun form(request: Request): List<Pair<String, String>> {
        val body = request.body as FormBody
        return (0 until body.size).map { body.name(it) to body.value(it) }
    }

    @Test
    fun `with the private access key the file goes under tokenpluginfile`() {
        val request = MoodleFileUrls.downloadRequest(file, accessKey = "abc", token = "tok")!!

        assertEquals("GET", request.method)
        assertEquals(
            "https://moodle2.ntust.edu.tw/tokenpluginfile.php/abc/12/mod_forum/attachment/34/Week%201.pdf?forcedownload=1",
            request.url.toString(),
        )
    }

    @Test
    fun `without the key the token goes in the form to the web-service path, never in the URL`() {
        val request = MoodleFileUrls.downloadRequest(file, accessKey = null, token = "tok")!!

        assertEquals("POST", request.method)
        assertEquals(
            "https://moodle2.ntust.edu.tw/webservice/pluginfile.php/12/mod_forum/attachment/34/Week%201.pdf?forcedownload=1",
            request.url.toString(),
        )
        assertEquals(listOf("token" to "tok"), form(request))
    }

    @Test
    fun `a token already in the link is not sent along`() {
        val request = MoodleFileUrls.downloadRequest(
            "https://moodle2.ntust.edu.tw/pluginfile.php/1/a.pdf?token=old",
            accessKey = "",
            token = "tok",
        )!!

        assertEquals("https://moodle2.ntust.edu.tw/webservice/pluginfile.php/1/a.pdf", request.url.toString())
        assertFalse("old" in request.url.toString())
        assertEquals(listOf("token" to "tok"), form(request))
    }

    private val site = "https://moodle2.ntust.edu.tw"

    /** No request either way, and not a file the app downloads. */
    private fun assertNoDownload(url: String) {
        assertNull(url, MoodleFileUrls.downloadRequest(url, accessKey = "abc", token = "tok"))
        assertNull(url, MoodleFileUrls.downloadRequest(url, accessKey = null, token = "tok"))
        assertFalse(url, MoodleFileUrls.isMoodleFile(url))
    }

    @Test
    fun `a file downloads from the site's exact origin alone, port included, as on iOS`() {
        assertEquals(
            "$site/tokenpluginfile.php/abc/1/a.pdf",
            MoodleFileUrls.downloadRequest("https://MOODLE2.ntust.edu.tw:443/pluginfile.php/1/a.pdf", "abc", "tok")!!.url.toString(),
        )
        listOf(
            "https://moodle2.ntust.edu.tw:8443/pluginfile.php/1/a.pdf",
            "https://moodle2.ntust.edu.tw:444/webservice/pluginfile.php/1/a.pdf",
            "https://moodle2.ntust.edu.tw./pluginfile.php/1/a.pdf",
            "https://user:pw@moodle2.ntust.edu.tw/pluginfile.php/1/a.pdf",
        ).forEach(::assertNoDownload)
    }

    @Test
    fun `a file path with a dot segment, raw or encoded, downloads nothing`() {
        listOf(
            // Each of these OkHttp, or the server, would read as another path than the one written.
            "$site/pluginfile.php/1/../a.pdf",
            "$site/pluginfile.php/1/./a.pdf",
            "$site/pluginfile.php/1/%2e%2e/a.pdf",
            "$site/webservice/pluginfile.php/1/%2E%2e/a.pdf",
            "$site/pluginfile.php/1/%252e%252e/a.pdf",
            "$site/pluginfile.php/1/..;/a.pdf",
            "$site/pluginfile.php/1/a%2f..%2fb.pdf",
            "$site/pluginfile.php/1/a%5C..%5Cb.pdf",
            "$site/pluginfile.php/1/a\\..\\b.pdf",
            "$site/plugin%66ile.php/1/a.pdf",
        ).forEach(::assertNoDownload)
    }

    @Test
    fun `a dot segment encoded three times, as deep as iOS decodes it, downloads nothing`() {
        listOf(
            "$site/pluginfile.php/1/%25252e%25252e/a.pdf",
            "$site/webservice/pluginfile.php/1/%25252E%25252E%253B/a.pdf",
            "$site/pluginfile.php/1/a%25252f..%25252fb.pdf",
        ).forEach {
            assertNoDownload(it)
            assertFalse(it, MoodleFileUrls.isFileSource(it))
        }
    }

    @Test
    fun `a file whose own name holds a percent sign or an escaped slash downloads, as on dev, but is no page image`() {
        // Moodle finds a stored file by its name, so a slash that name holds is no path of the server's.
        assertEquals(
            "$site/tokenpluginfile.php/abc/42/mod_folder/content/0/notes%252F2026.pdf?forcedownload=1",
            MoodleFileUrls.downloadRequest("$site/webservice/pluginfile.php/42/mod_folder/content/0/notes%252F2026.pdf?forcedownload=1", "abc", "tok")!!.url.toString(),
        )
        assertEquals(
            "$site/webservice/pluginfile.php/42/mod_folder/content/0/report%2520final.pdf",
            MoodleFileUrls.downloadRequest("$site/pluginfile.php/42/mod_folder/content/0/report%2520final.pdf", null, "tok")!!.url.toString(),
        )
        for (name in listOf("notes%252F2026.pdf", "a%25252fb.pdf", "a%2Fb.pdf", "a%25252Fb%25252F2026.pdf")) {
            val url = "$site/pluginfile.php/42/mod_folder/content/0/$name"
            assertTrue(url, MoodleFileUrls.isMoodleFile(url))
            // A page's image keeps the stricter rule: no segment that decodes to a slash.
            assertFalse(url, MoodleFileUrls.isFileSource(url))
        }
        assertTrue(MoodleFileUrls.isFileSource("$site/pluginfile.php/42/mod_folder/content/0/report%2520final.pdf"))
    }

    @Test
    fun `a file named with dots and a semicolon downloads, while a dot segment alone does not`() {
        // Moodle permits a file named `..;rubric.pdf`; a segment that is only `..` or `..;` is no name.
        assertEquals(
            "$site/tokenpluginfile.php/abc/42/mod_folder/content/0/..;rubric.pdf",
            MoodleFileUrls.downloadRequest("$site/pluginfile.php/42/mod_folder/content/0/..%3Brubric.pdf", "abc", "tok")!!.url.toString(),
        )
        assertTrue(MoodleFileUrls.isMoodleFile("$site/pluginfile.php/42/mod_folder/content/0/.;notes.pdf"))
        listOf("..", "%2e%2e", "..;", "..%3B", ".;", "%252e%252e%253b").forEach {
            assertNoDownload("$site/pluginfile.php/42/mod_folder/content/0/$it/a.pdf")
        }
        // So does a page's image, by the same names.
        for (name in listOf("..;rubric.png", ".;a.png", "...", "%2e%2e%3Brubric.png")) {
            assertTrue(name, MoodleFileUrls.isFileSource("$site/pluginfile.php/42/mod_page/content/0/$name"))
        }
        for (name in listOf(".", "..", ".;", "..;", "%2e%2e%3b", "%252e%252e%253b")) {
            assertFalse(name, MoodleFileUrls.isFileSource("$site/pluginfile.php/42/mod_page/content/0/$name/b.png"))
        }
    }

    @Test
    fun `a token item never rides along, its name encoded any way iOS decodes it, in any case`() {
        val request = MoodleFileUrls.downloadRequest(
            "$site/pluginfile.php/1/a.pdf?%2574oken=old&WSTOKEN=x&%25%37%37stoken=y&%25252574oken=z&forcedownload=1",
            accessKey = "abc",
            token = "tok",
        )!!

        assertEquals("$site/tokenpluginfile.php/abc/1/a.pdf?forcedownload=1", request.url.toString())
    }

    @Test
    fun `no key ever goes to another site or path`() {
        assertNull(MoodleFileUrls.downloadRequest("https://example.com/pluginfile.php/1/a.pdf", "abc", "tok"))
        assertNull(MoodleFileUrls.downloadRequest("http://moodle2.ntust.edu.tw/pluginfile.php/1/a.pdf", "abc", "tok"))
        assertNull(MoodleFileUrls.downloadRequest("https://moodle2.ntust.edu.tw/course/view.php?id=1", "abc", "tok"))
    }
}
