package org.ntust.app.tigerduck.network.moodle

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.shared.tls.TrustedLeaf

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
    fun `a local site may keep the SHA-256 of its own leaf, in lowercase hex alone`() {
        val pin = "ab".repeat(32)

        assertEquals(pin, MoodleSite.LocalMoodle.of("https://192.168.1.20:8443", "t", "p", pin)?.certSha256)
        assertNull(MoodleSite.LocalMoodle.of("https://192.168.1.20:8443", "t", "p", null)?.certSha256)
        assertNull(MoodleSite.LocalMoodle.of("https://192.168.1.20:8443", "t", "p", "AB".repeat(32)))
        assertNull(MoodleSite.LocalMoodle.of("https://192.168.1.20:8443", "t", "p", "ab".repeat(31)))
    }

    @Test
    fun `no pin is taken for NTUST's, TigerDuck's or a pinned host, which stay as they were without one`() {
        val pin = "ab".repeat(32)
        listOf(
            "https://moodle2.ntust.edu.tw",
            "https://x.ntust.edu.tw:8443",
            "https://NTUST.edu.tw",
            "https://api.tigerduck.app",
            "https://tigerduck.app:8443",
        ).forEach { site ->
            assertNull(site, MoodleSite.LocalMoodle.of(site, "t", "p", pin))
            assertNotNull(site, MoodleSite.LocalMoodle.of(site, "t", "p", null))
        }
    }

    @Test
    fun `the trusted leaf is the applied local site's pin, at its host and port`() {
        assertNull(MoodleSite.trustedLeaf())
        MoodleSite.setLocalMoodle(local("https://192.168.1.20:8443"))
        assertNull(MoodleSite.trustedLeaf())

        MoodleSite.setLocalMoodle(MoodleSite.LocalMoodle.of("https://192.168.1.20:8443", "t", "p", "ab".repeat(32)))
        val leaf = MoodleSite.trustedLeaf()!!
        assertEquals("192.168.1.20", leaf.host)
        assertEquals(8443, leaf.port)
        assertEquals("ab".repeat(32), leaf.sha256)
    }

    @Test
    fun `a WebView goes past a certificate error at the pinned origin alone, for the pinned leaf alone`() {
        val leaf = HeldCertificate.Builder().commonName("moodle-dev").build().certificate
        val other = HeldCertificate.Builder().commonName("moodle-other").build().certificate
        val site = "https://192.168.1.20:8443"
        assertFalse("no local Moodle, as in a release build", MoodleSite.mayProceedPast("$site/login/index.php", leaf))

        MoodleSite.setLocalMoodle(MoodleSite.LocalMoodle.of(site, "t", "p", TrustedLeaf.sha256Of(leaf)))

        assertTrue(MoodleSite.mayProceedPast("$site/login/index.php", leaf))
        assertFalse(MoodleSite.mayProceedPast("https://192.168.1.20/login/index.php", leaf))
        assertFalse(MoodleSite.mayProceedPast("https://192.168.1.20:9443/", leaf))
        assertFalse(MoodleSite.mayProceedPast("http://192.168.1.20:8443/", leaf))
        assertFalse(MoodleSite.mayProceedPast("https://192.168.1.21:8443/", leaf))
        assertFalse(MoodleSite.mayProceedPast("$site/", other))
        assertFalse(MoodleSite.mayProceedPast("$site/", null))
        assertFalse(MoodleSite.mayProceedPast(null, leaf))
        // The sign-in page's pin, before it is applied.
        assertTrue(MoodleSite.mayProceedPast("https://10.0.2.2:8443/", other, TrustedLeaf("10.0.2.2", 8443, TrustedLeaf.sha256Of(other))))
    }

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
        assertTrue(MoodleSite.isOnSite("https", "MOODLE2.ntust.edu.tw", -1))
        assertFalse(MoodleSite.isOnSite("http://moodle2.ntust.edu.tw/my/"))
        assertFalse(MoodleSite.isOnSite("https://example.com/my/"))
        assertEquals("moodle2.ntust.edu.tw", MoodleSite.authority)

        MoodleSite.setLocalMoodle(local())
        assertTrue(MoodleSite.isOnSite("https://localhost:8443/my/"))
        assertFalse(MoodleSite.isOnSite("https://localhost/my/"))
        assertFalse(MoodleSite.isOnSite("https", "localhost", -1))
        assertTrue(MoodleSite.isOnSite("https", "localhost", 8443))
        assertFalse(MoodleSite.isOnSite("https://moodle2.ntust.edu.tw/my/"))
        assertEquals("localhost:8443", MoodleSite.authority)
    }
}
