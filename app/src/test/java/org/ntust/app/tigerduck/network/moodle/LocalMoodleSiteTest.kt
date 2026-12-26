package org.ntust.app.tigerduck.network.moodle

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.network.MoodleService
import org.ntust.app.tigerduck.network.MoodleWebserviceError
import org.ntust.app.tigerduck.network.model.MoodleAssignmentNode
import org.ntust.app.tigerduck.shared.tls.PinPolicy
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodlePage
import java.time.Instant

/**
 * A debug build pointed at a local Moodle on its own port: every Moodle address follows it, and a
 * token or key goes to that exact origin alone, never to another port, scheme or host, nor a token
 * of NTUST's to it.
 */
class LocalMoodleSiteTest {

    @Before
    fun pointAtLocal() = MoodleSite.setLocalMoodle(MoodleSite.LocalMoodle.of(LOCAL, TOKEN, PRIVATE)!!)

    @After
    fun backToNtust() = MoodleSite.setLocalMoodle(null)

    @Test
    fun `the web service and uploads go to the local site`() {
        assertEquals("$LOCAL/webservice/rest/server.php?moodlewsrestformat=json&wsfunction=f", MoodleWebservice.url("f"))
        assertEquals("$LOCAL/webservice/upload.php", MoodleWebservice.UPLOAD_URL)
        assertEquals(LOCAL_HOST, MoodleWebservice.request("f", TOKEN, emptyList()).url.host)
        assertEquals(8443, MoodleWebservice.request("f", TOKEN, emptyList()).url.port)
    }

    @Test
    fun `a token not the local site's own is refused before it goes out, as an invalid one`() {
        assertThrows(MoodleWebserviceError.InvalidToken::class.java) { MoodleWebservice.request("f", NTUST_TOKEN, emptyList()) }
        assertThrows(MoodleWebserviceError.InvalidToken::class.java) {
            MoodleFileUrls.downloadRequest("$LOCAL/pluginfile.php/1/a.pdf", accessKey = null, token = NTUST_TOKEN)
        }

        assertNotNull(MoodleWebservice.request("f", TOKEN, emptyList()))
    }

    @Test
    fun `a file's key goes to the exact local origin alone`() {
        val request = MoodleFileUrls.downloadRequest("$LOCAL/webservice/pluginfile.php/12/mod_forum/attachment/34/a.pdf", accessKey = "abc", token = TOKEN)!!

        assertEquals("$LOCAL/tokenpluginfile.php/abc/12/mod_forum/attachment/34/a.pdf", request.url.toString())
        listOf(
            "https://localhost/pluginfile.php/1/a.pdf",
            "https://localhost:443/pluginfile.php/1/a.pdf",
            "https://localhost:9443/pluginfile.php/1/a.pdf",
            "http://localhost:8443/pluginfile.php/1/a.pdf",
            "https://127.0.0.1:8443/pluginfile.php/1/a.pdf",
            "https://moodle2.ntust.edu.tw/pluginfile.php/1/a.pdf",
        ).forEach {
            assertNull(it, MoodleFileUrls.downloadRequest(it, accessKey = "abc", token = TOKEN))
            assertNull(it, MoodleFileUrls.downloadRequest(it, accessKey = null, token = TOKEN))
        }
        assertEquals("$LOCAL/pluginfile.php/1/a.pdf", MoodleFileUrls.webUrl("$LOCAL/webservice/pluginfile.php/1/a.pdf?token=old"))
    }

    @Test
    fun `a local site's file downloads at its exact origin, its port kept, and a dot segment there downloads nothing`() {
        assertEquals("$LOCAL/webservice/pluginfile.php/1/a.pdf", MoodleFileUrls.downloadRequest("$LOCAL/pluginfile.php/1/a.pdf", null, TOKEN)!!.url.toString())
        assertTrue(MoodleFileUrls.isMoodleFile("$LOCAL/pluginfile.php/1/a.pdf"))
        listOf("$LOCAL/pluginfile.php/1/../a.pdf", "$LOCAL/pluginfile.php/1/%2e%2e/a.pdf", "$LOCAL/pluginfile.php/1/%252E%252E/a.pdf").forEach {
            assertNull(it, MoodleFileUrls.downloadRequest(it, accessKey = "abc", token = TOKEN))
            assertNull(it, MoodleFileUrls.downloadRequest(it, accessKey = null, token = TOKEN))
            assertFalse(it, MoodleFileUrls.isMoodleFile(it))
        }

        MoodleSite.setLocalMoodle(MoodleSite.LocalMoodle.of("https://[::1]:8443", TOKEN, PRIVATE))
        assertEquals(
            "https://[::1]:8443/tokenpluginfile.php/abc/1/a.pdf",
            MoodleFileUrls.downloadRequest("https://[::1]:8443/pluginfile.php/1/a.pdf", "abc", TOKEN)!!.url.toString(),
        )
        assertNull(MoodleFileUrls.downloadRequest("https://[::1]/pluginfile.php/1/a.pdf", "abc", TOKEN))
    }

    @Test
    fun `the browser signs in to the exact local origin alone`() {
        assertTrue(MoodleAutologin.isSignInTarget("$LOCAL/course/view.php?id=2"))
        listOf(
            "https://localhost/course/view.php?id=2",
            "https://localhost:9443/course/view.php?id=2",
            "http://localhost:8443/course/view.php?id=2",
            "https://moodle2.ntust.edu.tw/course/view.php?id=2",
            "$LOCAL/login/index.php",
        ).forEach { assertFalse(it, MoodleAutologin.isSignInTarget(it)) }

        val key = MoodleAutologin.Key(userId = 7, value = "onetime", autologinUrl = "$LOCAL/admin/tool/mobile/autologin.php")
        val signed = MoodleAutologin.signedInUrl(key, "$LOCAL/my/")!!
        assertTrue(signed, signed.startsWith("$LOCAL/admin/tool/mobile/autologin.php?userid=7&key=onetime"))
        listOf(
            "https://localhost/admin/tool/mobile/autologin.php",
            "https://localhost:9443/admin/tool/mobile/autologin.php",
            "http://localhost:8443/admin/tool/mobile/autologin.php",
            "https://moodle2.ntust.edu.tw/admin/tool/mobile/autologin.php",
        ).forEach { assertNull(it, MoodleAutologin.signedInUrl(key.copy(autologinUrl = it), "$LOCAL/my/")) }
    }

    @Test
    fun `a member's own picture on an IPv6 local site is its own too`() {
        MoodleSite.setLocalMoodle(MoodleSite.LocalMoodle.of("https://[::1]:8443", TOKEN, PRIVATE))

        assertTrue(MoodleJson.isOwnPicture("https://[::1]:8443/pluginfile.php/5/user/icon/boost/f1"))
        assertFalse(MoodleJson.isOwnPicture("https://[::1]/pluginfile.php/5/user/icon/boost/f1"))
    }

    @Test
    fun `a member's own picture is one on the local site`() {
        assertTrue(MoodleJson.isOwnPicture("$LOCAL/pluginfile.php/5/user/icon/boost/f1"))
        assertFalse(MoodleJson.isOwnPicture("https://localhost/pluginfile.php/5/user/icon/boost/f1"))
        assertFalse(MoodleJson.isOwnPicture("https://moodle2.ntust.edu.tw/pluginfile.php/5/user/icon/boost/f1"))
    }

    @Test
    fun `pages, the Moodle app's links and an assignment's address name the local site, port and all`() {
        assertEquals("$LOCAL/mod/assign/view.php?id=9", MoodlePage.webUrl(MoodlePage.assignment(9)))
        assertEquals("moodlemobile://$LOCAL?redirect=/mod/assign/view.php?id%3D9", MoodlePage.deepLink(MoodlePage.assignment(9)))

        val listed = MoodleService.listedAssignment(
            MoodleAssignmentNode(id = 1, cmid = 9, name = "HW", duedate = 0),
            courseNo = "CS1001301",
            courseName = "Calculus",
            semester = "1142",
            confirmed = emptyMap(),
            status = null,
            cachedExtensions = emptyMap(),
        )
        assertEquals("$LOCAL/mod/assign/view.php?id=9", listed.moodleUrl)
        assertEquals("moodlemobile://$LOCAL?redirect=/mod/assign/view.php?id=9", listed.moodleDeepLink)
        val cached = Assignment("1", "CS1001301", "Calculus", "HW", null, moodleUrl = "$LOCAL/mod/assign/view.php?id=9")
        assertEquals(listed.moodleDeepLink, cached.moodleDeepLink)
    }

    @Test
    fun `a relative link in Moodle's text reads against the local site`() {
        assertTrue(MoodleHtmlText.markdown("""<a href="/course/view.php?id=2">course</a>""").contains("$LOCAL/course/view.php?id=2"))
    }

    @Test
    fun `no pin set covers the local host, while NTUST's stays pinned`() {
        val pins = PinPolicy(appVersion = 1)
        val now = Instant.now()

        assertNull(pins.setFor(MoodleSite.host, now))
        assertNull(pins.setFor("moodle-sam.samloc.org", now))
        assertNotNull(pins.setFor(MoodleSite.NTUST_HOST, now))
    }

    private companion object {
        const val LOCAL = "https://localhost:8443"
        const val LOCAL_HOST = "localhost"
        const val TOKEN = "local-made-up"
        const val PRIVATE = "local-private-made-up"
        const val NTUST_TOKEN = "ntust-made-up"
    }
}
