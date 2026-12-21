package org.ntust.app.tigerduck.network.moodle

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * What the share sheet hands another app for a Moodle link: on Moodle's host, NTUST's or a local
 * site's, never a token, a key in the path or a user, whether or not the app downloads the file;
 * any other address as it was.
 */
class MoodleShareableUrlTest {

    @After
    fun backToNtust() = MoodleSite.setLocalMoodle(null)

    @Test
    fun `a web-service file on NTUST's site goes as the web path, with no token`() {
        assertEquals(
            "https://moodle2.ntust.edu.tw/pluginfile.php/1/mod_forum/attachment/2/a.pdf?forcedownload=1",
            MoodleFileUrls.shareable("https://moodle2.ntust.edu.tw/webservice/pluginfile.php/1/mod_forum/attachment/2/a.pdf?token=secret&forcedownload=1"),
        )
    }

    @Test
    fun `a key in a tokenpluginfile path goes, leaving the plain file path`() {
        assertEquals(
            "https://moodle2.ntust.edu.tw/pluginfile.php/1/a.pdf",
            MoodleFileUrls.shareable("https://moodle2.ntust.edu.tw/tokenpluginfile.php/secretkey/1/a.pdf"),
        )
    }

    @Test
    fun `credentials go from any page of NTUST's host, on any port or scheme, a file or not`() {
        assertEquals(
            "https://moodle2.ntust.edu.tw/mod/url/view.php?id=3",
            MoodleFileUrls.shareable("https://moodle2.ntust.edu.tw/mod/url/view.php?id=3&wstoken=secret&privatetoken=secret"),
        )
        assertEquals(
            "http://moodle2.ntust.edu.tw:8080/pluginfile.php/1/a.pdf",
            MoodleFileUrls.shareable("http://moodle2.ntust.edu.tw:8080/webservice/pluginfile.php/1/a.pdf?TOKEN=secret"),
        )
        assertEquals(
            "https://moodle2.ntust.edu.tw/course/view.php?id=2",
            MoodleFileUrls.shareable("https://user:secret@moodle2.ntust.edu.tw/course/view.php?id=2"),
        )
        assertEquals("https://moodle2.ntust.edu.tw/my/", MoodleFileUrls.shareable("https://moodle2.ntust.edu.tw/my/"))
    }

    @Test
    fun `an autologin link goes without its one-time key`() {
        assertEquals(
            "https://moodle2.ntust.edu.tw/admin/tool/mobile/autologin.php?userid=7&urltogo=https%3A%2F%2Fmoodle2.ntust.edu.tw%2Fmy%2F",
            MoodleFileUrls.shareable("https://moodle2.ntust.edu.tw/admin/tool/mobile/autologin.php?userid=7&key=secret&urltogo=https%3A%2F%2Fmoodle2.ntust.edu.tw%2Fmy%2F"),
        )
        // As the server reads the path: a doubled slash, %-encoding, a path parameter or path info.
        listOf(
            "https://moodle2.ntust.edu.tw//admin/tool/mobile/autologin.php?key=secret",
            "https://moodle2.ntust.edu.tw/admin/tool/mobile/%61utologin.php?key=secret",
            "https://moodle2.ntust.edu.tw/admin/tool/mobile/autologin.php;x/more?key=secret",
            "https://moodle2.ntust.edu.tw/ADMIN/tool/mobile/autologin.php?key=secret",
        ).forEach { assertFalse(it, MoodleFileUrls.shareable(it).contains("secret")) }
        // A page that only names a key of its own keeps it.
        assertEquals("https://moodle2.ntust.edu.tw/mod/glossary/view.php?id=3&key=k", MoodleFileUrls.shareable("https://moodle2.ntust.edu.tw/mod/glossary/view.php?id=3&key=k"))
    }

    @Test
    fun `NTUST's host spelled with its trailing dot loses its credentials too`() {
        assertEquals(
            "https://moodle2.ntust.edu.tw./pluginfile.php/1/a.pdf",
            MoodleFileUrls.shareable("https://moodle2.ntust.edu.tw./webservice/pluginfile.php/1/a.pdf?token=secret"),
        )
    }

    @Test
    fun `Moodle's own credential paths lose their credentials on any host, a former local site's among them`() {
        assertEquals(
            "https://192.168.1.20:8443/pluginfile.php/1/a.pdf?forcedownload=1",
            MoodleFileUrls.shareable("https://192.168.1.20:8443/webservice/pluginfile.php/1/a.pdf?token=secret&forcedownload=1"),
        )
        assertEquals("https://old.example/pluginfile.php/1/a.pdf", MoodleFileUrls.shareable("https://old.example/tokenpluginfile.php/secretkey/1/a.pdf"))
        assertEquals(
            "https://old.example/admin/tool/mobile/autologin.php?userid=7",
            MoodleFileUrls.shareable("https://old.example/admin/tool/mobile/autologin.php?userid=7&key=secret"),
        )
    }

    @Test
    fun `a link with nothing to strip comes back byte for byte, its port, case, encoding and fragment as written`() {
        listOf(
            "https://moodle2.ntust.edu.tw:8443/course/view.php?id=2&q=%7e#section-3",
            "https://MOODLE2.ntust.edu.tw:443/mod/forum/discuss.php?d=5#p12",
            "https://moodle2.ntust.edu.tw/webservice/pluginfile.php/1/a.pdf",
            "https://moodle2.ntust.edu.tw/pluginfile.php/1/a%20b.pdf?forcedownload=1",
            "http://moodle2.ntust.edu.tw./my/",
            "https://old.example/webservice/rest/server.php?wsfunction=f",
            // What OkHttp would write otherwise on a rebuild: raw non-ASCII and quotes in the query.
            "https://moodle2.ntust.edu.tw:8443/search/index.php?q=中&x='y'",
            "https://moodle2.ntust.edu.tw/mod/forum/search.php?search=\"a b\"&id=2",
        ).forEach { assertEquals(it, it, MoodleFileUrls.shareable(it)) }
    }

    @Test
    fun `a bare tokenpluginfile path, as Moodle writes it without slash arguments, loses its token on any host`() {
        assertEquals(
            "https://192.168.1.20:8443/tokenpluginfile.php?file=%2F1%2Fuser%2Ficon%2Ff1",
            MoodleFileUrls.shareable("https://192.168.1.20:8443/tokenpluginfile.php?file=%2F1%2Fuser%2Ficon%2Ff1&token=SECRET"),
        )
    }

    @Test
    fun `a credential goes by its decoded name, and the web service's REST script is a credential path`() {
        assertEquals(
            "https://moodle2.ntust.edu.tw/mod/url/view.php?id=3",
            MoodleFileUrls.shareable("https://moodle2.ntust.edu.tw/mod/url/view.php?id=3&w%73token=secret"),
        )
        assertEquals(
            "https://old.example/webservice/rest/server.php?wsfunction=f",
            MoodleFileUrls.shareable("https://old.example/webservice/rest/server.php?wstoken=secret&wsfunction=f"),
        )
        listOf(
            "https://old.example/tokenpluginfile.php/secretkey",
            "https://old.example/tokenpluginfile.php/secretkey/",
            "https://old.example//webservice/pluginfile.php/1/a.pdf?token=secret",
            "https://old.example/WEBSERVICE/pluginfile.php/1/a.pdf?TOKEN=secret",
        ).forEach { assertFalse(it, MoodleFileUrls.shareable(it).contains("secret")) }
    }

    @Test
    fun `a token name escaped again and again and a wstoken segment go from the site's links too, as the scrub reads them`() {
        assertEquals(
            "https://moodle2.ntust.edu.tw:8443/pluginfile.php/1/a.pdf?forcedownload=1",
            MoodleFileUrls.shareable("https://moodle2.ntust.edu.tw:8443/webservice/pluginfile.php/1/a.pdf?%2577stoken=S1&forcedownload=1"),
        )
        assertEquals(
            "https://moodle2.ntust.edu.tw/mod/url/view.php?id=3",
            MoodleFileUrls.shareable("https://moodle2.ntust.edu.tw/mod/url/view.php?id=3&%252574oken=S2"),
        )
        assertEquals(
            "https://moodle2.ntust.edu.tw/pluginfile.php/1/a.pdf",
            MoodleFileUrls.shareable("https://moodle2.ntust.edu.tw/webservice/pluginfile.php/1/wstoken/S3/a.pdf"),
        )
        assertEquals("https://example.com/a/wstoken/theirs/b", MoodleFileUrls.shareable("https://example.com/a/wstoken/theirs/b"))
    }

    @Test
    fun `a link whose host a backslash ends keeps that host, the one a browser opens, and loses its token and key`() {
        assertEquals("https://moodle2.ntust.edu.tw/@evil.example/", MoodleFileUrls.shareable("https://moodle2.ntust.edu.tw\\@evil.example/?token=S1"))
        assertEquals(
            "https://moodle2.ntust.edu.tw/@evil.example/pluginfile.php/1/a.pdf",
            MoodleFileUrls.shareable("https://moodle2.ntust.edu.tw\\@evil.example/tokenpluginfile.php/KEY2/1/a.pdf"),
        )
        assertEquals("https://evil.example/join?token=theirs", MoodleFileUrls.shareable("https://evil.example/join?token=theirs"))
    }

    @Test
    fun `a path read past backslashes loses its wstoken and key, and another site's keeps its parameters as a browser reads it`() {
        assertEquals("https://moodle2.ntust.edu.tw/pluginfile.php/1/a.pdf", MoodleFileUrls.shareable("https://moodle2.ntust.edu.tw/pluginfile.php\\wstoken\\SECRET1/1/a.pdf"))
        assertEquals("https://moodle2.ntust.edu.tw/pluginfile.php/1/a.pdf", MoodleFileUrls.shareable("https://moodle2.ntust.edu.tw/tokenpluginfile.php\\KEY2\\1/a.pdf"))
        assertEquals("https://moodle2.ntust.edu.tw/pluginfile.php/1/a.pdf", MoodleFileUrls.shareable("https://moodle2.ntust.edu.tw/pluginfile.php%5Cwstoken\\SECRET3/1/a.pdf"))
        assertEquals("https://example.com/a/b?token=theirs", MoodleFileUrls.shareable("https://example.com/a\\b?token=theirs"))
    }

    @Test
    fun `a dotted local site's own links lose their credentials, dotted or not`() {
        MoodleSite.setLocalMoodle(MoodleSite.LocalMoodle.of("https://moodle.local.:8443", "local-made-up", null)!!)

        assertEquals("https://moodle.local:8443/mod/url/view.php?id=3", MoodleFileUrls.shareable("https://moodle.local:8443/mod/url/view.php?id=3&token=x"))
        assertEquals("https://moodle.local.:8443/mod/url/view.php?id=3", MoodleFileUrls.shareable("https://moodle.local.:8443/mod/url/view.php?id=3&token=x"))
    }

    @Test
    fun `another site's address goes as it is`() {
        listOf("https://example.com/a.pdf?token=theirs", "https://localhost:8443/pluginfile.php/1/a.pdf?token=t", "not a url").forEach {
            assertEquals(it, MoodleFileUrls.shareable(it))
        }
    }

    @Test
    fun `on a local site its own host loses its credentials too, and so does NTUST's`() {
        MoodleSite.setLocalMoodle(MoodleSite.LocalMoodle.of("https://localhost:8443", "local-made-up", null)!!)

        assertEquals(
            "https://localhost:8443/pluginfile.php/1/a.pdf",
            MoodleFileUrls.shareable("https://localhost:8443/webservice/pluginfile.php/1/a.pdf?token=local-made-up"),
        )
        assertEquals("https://localhost:9443/a.pdf", MoodleFileUrls.shareable("https://localhost:9443/a.pdf?token=x"))
        assertEquals(
            "https://moodle2.ntust.edu.tw/pluginfile.php/1/a.pdf",
            MoodleFileUrls.shareable("https://moodle2.ntust.edu.tw/webservice/pluginfile.php/1/a.pdf?token=x"),
        )
    }
}
