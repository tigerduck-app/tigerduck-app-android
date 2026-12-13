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
