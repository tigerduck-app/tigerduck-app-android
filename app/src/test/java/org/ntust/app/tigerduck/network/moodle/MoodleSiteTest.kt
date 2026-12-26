package org.ntust.app.tigerduck.network.moodle

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.shared.tls.UnverifiedOrigin

/** [MoodleSite]: NTUST's Moodle unless a debug build points the app at a local one. */
class MoodleSiteTest {

    @After
    fun backToNtust() = MoodleSite.setLocalMoodle(null)

    private fun local(site: String = "https://localhost:8443", token: String = "local-made-up", privateToken: String? = "private-made-up") =
        MoodleSite.LocalMoodle.of(site, token, privateToken)!!

    @Test
    fun `by default it is NTUST's Moodle`() {
        assertNull(MoodleSite.local)
        assertEquals("https://moodle2.ntust.edu.tw", MoodleSite.origin)
        assertEquals("moodle2.ntust.edu.tw", MoodleSite.host)
        assertEquals(MoodleSite.NTUST_ORIGIN, MoodleSite.origin)
        assertEquals(MoodleSite.NTUST_HOST, MoodleSite.host)
        assertEquals(443, MoodleSite.port)
        assertTrue(MoodleSite.isSite("https://moodle2.ntust.edu.tw/my/".toHttpUrl()))
    }

    @Test
    fun `the site is https on its own host and port alone`() {
        assertFalse(MoodleSite.isSite("http://moodle2.ntust.edu.tw/my/".toHttpUrl()))
        assertFalse(MoodleSite.isSite("https://example.com/my/".toHttpUrl()))
        assertFalse(MoodleSite.isSite("https://moodle2.ntust.edu.tw.example.com/".toHttpUrl()))
        assertFalse(MoodleSite.isSite("https://moodle2.ntust.edu.tw:8443/my/".toHttpUrl()))
        assertTrue(MoodleSite.isSite("https://MOODLE2.ntust.edu.tw:443/my/".toHttpUrl()))
        assertFalse(MoodleSite.isSite("not a url"))
        assertTrue(MoodleSite.isSite("https://Moodle2.NTUST.edu.tw/course/view.php?id=1"))
    }

    @Test
    fun `a host check reads the host alone, in any case`() {
        assertTrue(MoodleSite.isHost("MOODLE2.ntust.edu.tw"))
        assertFalse(MoodleSite.isHost("ssoam2.ntust.edu.tw"))
        assertFalse(MoodleSite.isHost(null))
    }

    @Test
    fun `a local site carries its port in its origin, and only its own port is the site`() {
        MoodleSite.setLocalMoodle(local())

        assertEquals("https://localhost:8443", MoodleSite.origin)
        assertEquals("localhost", MoodleSite.host)
        assertEquals(8443, MoodleSite.port)
        assertTrue(MoodleSite.isSite("https://LOCALHOST:8443/my/".toHttpUrl()))
        assertFalse(MoodleSite.isSite("https://localhost/my/".toHttpUrl()))
        assertFalse(MoodleSite.isSite("https://localhost:9443/my/".toHttpUrl()))
        assertFalse(MoodleSite.isSite("http://localhost:8443/my/".toHttpUrl()))
        assertFalse(MoodleSite.isSite("https://moodle2.ntust.edu.tw/my/".toHttpUrl()))
        assertTrue(MoodleSite.isLocal("https://localhost:8443/course/view.php?id=2".toHttpUrl()))
    }

    @Test
    fun `a local site on the default port has no port in its origin`() {
        MoodleSite.setLocalMoodle(local("https://moodle-dev.example.org/"))

        assertEquals("https://moodle-dev.example.org", MoodleSite.origin)
        assertEquals(443, MoodleSite.port)
    }

    @Test
    fun `clearing the override is NTUST's Moodle again`() {
        MoodleSite.setLocalMoodle(local())
        MoodleSite.setLocalMoodle(null)

        assertNull(MoodleSite.local)
        assertEquals("https://moodle2.ntust.edu.tw", MoodleSite.origin)
        assertFalse(MoodleSite.isLocal("https://localhost:8443/my/".toHttpUrl()))
        assertFalse(MoodleSite.isLocal("https://moodle2.ntust.edu.tw/my/".toHttpUrl()))
    }

    @Test
    fun `a local site is an https origin with nothing after it`() {
        assertEquals("https://localhost:8443", MoodleSite.LocalMoodle.of("https://localhost:8443/", "t", null)?.let { MoodleSite.originOf(it.origin) })
        listOf(
            "http://localhost:8443",
            "https://localhost:8443/moodle",
            "https://localhost:8443/?a=b",
            "https://localhost:8443/#top",
            "https://user:pass@localhost:8443",
            "localhost:8443",
            "",
        ).forEach { assertNull(it, MoodleSite.LocalMoodle.of(it, "t", null)) }
        assertNull(MoodleSite.LocalMoodle.of("https://localhost:8443", " ", null))
    }

    @Test
    fun `a local site's tokens are never in what it says of itself`() {
        val moodle = local(token = "secret-token", privateToken = "secret-private")

        assertFalse("secret" in moodle.toString())
        assertTrue("localhost:8443" in moodle.toString())
    }

    @Test
    fun `NTUST's, TigerDuck's and pinned hosts are never a local site`() {
        listOf(
            "https://moodle2.ntust.edu.tw",
            "https://x.ntust.edu.tw:8443",
            "https://NTUST.edu.tw",
            "https://api.tigerduck.app",
            "https://tigerduck.app:8443",
        ).forEach { site ->
            assertNull(site, MoodleSite.LocalMoodle.of(site, "t", "p"))
            assertNull(site, MoodleSite.LocalMoodle.originUrl(site))
        }
        assertNotNull(MoodleSite.LocalMoodle.of("https://192.168.1.20:8443", "t", "p"))
    }

    @Test
    fun `the unverified origin is the applied local site's, its host and port`() {
        assertNull(MoodleSite.unverifiedOrigin())

        MoodleSite.setLocalMoodle(local("https://192.168.1.20:8443"))

        val origin = MoodleSite.unverifiedOrigin()!!
        assertEquals("192.168.1.20", origin.host)
        assertEquals(8443, origin.port)
    }

    @Test
    fun `a WebView goes past a certificate error at the local origin alone`() {
        val site = "https://192.168.1.20:8443"
        assertFalse("no local Moodle, as in a release build", mayProceedPast("$site/login/index.php"))

        MoodleSite.setLocalMoodle(local(site))

        assertTrue(mayProceedPast("$site/login/index.php"))
        assertTrue(mayProceedPast("https://192.168.1.20:8443"))
        assertFalse(mayProceedPast("https://192.168.1.20/login/index.php"))
        assertFalse(mayProceedPast("https://192.168.1.20:9443/"))
        assertFalse(mayProceedPast("http://192.168.1.20:8443/"))
        assertFalse(mayProceedPast("https://192.168.1.21:8443/"))
        assertFalse(mayProceedPast("https://moodle2.ntust.edu.tw/"))
        assertFalse(mayProceedPast(null))
        // The sign-in page's origin, before it is applied.
        assertTrue(mayProceedPast("https://10.0.2.2:8443/login/index.php", UnverifiedOrigin("10.0.2.2", 8443)))
    }

    @Test
    fun `a host the pins in force cover, a signed document's too, is never gone past`() {
        MoodleSite.setLocalMoodle(local("https://192.168.1.20:8443"))

        assertFalse(MoodleSite.mayProceedPast("https://192.168.1.20:8443/", MoodleSite.unverifiedOrigin(), pinned = { it == "192.168.1.20" }))
    }

    /** As the TigerDuck browser asks, with no pin set over the host. */
    private fun mayProceedPast(url: String?, origin: UnverifiedOrigin? = MoodleSite.unverifiedOrigin()) =
        MoodleSite.mayProceedPast(url, origin, pinned = { false })

    @Test
    fun `a local site takes its own token alone, NTUST's any`() {
        assertTrue(MoodleSite.ownsToken("ntust-made-up"))

        MoodleSite.setLocalMoodle(local(token = "local-made-up"))
        assertTrue(MoodleSite.ownsToken("local-made-up"))
        assertFalse(MoodleSite.ownsToken("ntust-made-up"))
    }

    @Test
    fun `on the site is NTUST's host on any port, or a local site's exact origin`() {
        assertTrue(MoodleSite.isOnSite("https://moodle2.ntust.edu.tw:8443/my/"))
        assertFalse(MoodleSite.isOnSite("http://moodle2.ntust.edu.tw/my/"))
        assertFalse(MoodleSite.isOnSite("https://example.com/my/"))
        assertEquals("moodle2.ntust.edu.tw", MoodleSite.authority)

        MoodleSite.setLocalMoodle(local())
        assertTrue(MoodleSite.isOnSite("https://localhost:8443/my/"))
        assertFalse(MoodleSite.isOnSite("https://localhost/my/"))
        assertFalse(MoodleSite.isOnSite("https://moodle2.ntust.edu.tw/my/"))
        assertEquals("localhost:8443", MoodleSite.authority)
    }
}
