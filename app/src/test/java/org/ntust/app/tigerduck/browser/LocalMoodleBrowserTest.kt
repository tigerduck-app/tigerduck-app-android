package org.ntust.app.tigerduck.browser

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.ntust.app.tigerduck.network.moodle.MoodleAutologin
import org.ntust.app.tigerduck.network.moodle.MoodleSite
import org.ntust.app.tigerduck.browser.sites.MoodleSite as MoodleBrowserSite

/**
 * The TigerDuck browser in a debug build pointed at a local Moodle on its own port: it loads and
 * signs in to that exact origin, hides and refuses its logout, and runs Moodle's page scripts
 * there, and goes back to NTUST's site once the override is cleared.
 */
class LocalMoodleBrowserTest {

    @Before
    fun pointAtLocal() = MoodleSite.setLocalMoodle(MoodleSite.LocalMoodle.of(LOCAL, "local-made-up", null)!!)

    @After
    fun backToNtust() = MoodleSite.setLocalMoodle(null)

    @Test
    fun `the local site loads inside on its own port, and no other port of its host`() {
        val allowlist = BrowserAllowlist.DEFAULT

        assertTrue(allowlist.allows("$LOCAL/course/view.php?id=2"))
        assertFalse(allowlist.allows("https://localhost:9443/course/view.php?id=2"))
        assertFalse(allowlist.allows("http://localhost:8443/course/view.php?id=2"))
        assertFalse(allowlist.allows("https://user@localhost:8443/"))

        MoodleSite.setLocalMoodle(null)
        assertFalse(allowlist.allows("$LOCAL/course/view.php?id=2"))
        assertTrue(allowlist.allows("https://moodle2.ntust.edu.tw/course/view.php?id=2"))
    }

    @Test
    fun `Moodle's sign-in handles the exact local origin alone`() {
        assertTrue(MoodleBrowserSignIn.isMoodle("$LOCAL/my/"))
        assertFalse(MoodleBrowserSignIn.isMoodle("https://localhost/my/"))
        assertFalse(MoodleBrowserSignIn.isMoodle("https://localhost:9443/my/"))
        assertFalse(MoodleBrowserSignIn.isMoodle("http://localhost:8443/my/"))
        assertFalse(MoodleBrowserSignIn.isMoodle("https://moodle2.ntust.edu.tw/my/"))
        assertTrue(MoodleBrowserSignIn.isMoodleSignInPage("$LOCAL/login/index.php"))
        assertTrue(MoodleBrowserSignIn.isMoodleReturnPage("$LOCAL/course/view.php?id=2"))
        assertTrue(MoodleBrowserSignIn.isMoodleSignInLink("$LOCAL/admin/tool/mobile/autologin.php?key=x"))
    }

    @Test
    fun `a page of the local site sends the browser to its sign-in by itself, as a school page does`() {
        val moodle = MoodleBrowserSignIn(
            MoodleAutologin(
                keySource = { error("no key asked for") },
                scope = CoroutineScope(Dispatchers.Unconfined),
                currentSignIn = { error("no key asked for") },
                hasPrivateToken = { false },
                canFetchPrivateToken = { false },
                fetchPrivateToken = { false },
            ),
        )

        assertTrue(moodle.signsInFrom("$LOCAL/course/view.php?id=2"))
        assertFalse(moodle.signsInFrom("https://localhost:9443/"))
        assertFalse(moodle.signsInFrom("https://example.com/"))
    }

    @Test
    fun `the local site's logout is hidden and refused, its port in the scripts' origins`() {
        assertTrue(BrowserRouting.isMoodleLogout("$LOCAL/login/logout.php?sesskey=made-up"))
        assertTrue(MoodleBrowserSite.LOGOUT_SELECTOR.contains("a[href^=\"$LOCAL/login/logout.php\"]"))
        assertEquals(setOf(LOCAL, "http://localhost:8443"), BrowserPageScripts.HIDE_LOGOUT_ORIGINS)
        assertEquals(setOf(LOCAL), BrowserPageScripts.TOUCH_PAN_ORIGINS)
        assertEquals(setOf(LOCAL), BrowserPageScripts.TOUCH_FOCUS_ORIGINS)
        assertTrue(BrowserPageScripts.HIDE_SCHOOL_LOGOUT.contains("var moodle = 'localhost';"))
        assertTrue("localhost" in BrowserSignInHosts)
    }

    @Test
    fun `a refused certificate on the local site opens at its front page on its own port`() {
        assertEquals("$LOCAL/", CertificateRefusal("$LOCAL/course/view.php?id=2&key=secret", "ab").pageToOpen)
        // Another service of the same host opens at Moodle's front page, not its own.
        assertEquals("$LOCAL/", CertificateRefusal("https://localhost:9443/admin?key=secret", "ab").pageToOpen)
    }

    @Test
    fun `cleared, every one of them is NTUST's again`() {
        MoodleSite.setLocalMoodle(null)

        assertEquals(setOf("https://moodle2.ntust.edu.tw", "http://moodle2.ntust.edu.tw"), BrowserPageScripts.HIDE_LOGOUT_ORIGINS)
        assertEquals(setOf("https://moodle2.ntust.edu.tw"), BrowserPageScripts.TOUCH_PAN_ORIGINS)
        assertFalse(MoodleBrowserSignIn.isMoodle("$LOCAL/my/"))
        assertFalse(BrowserRouting.isMoodleLogout("$LOCAL/login/logout.php"))
        assertFalse("localhost" in BrowserSignInHosts)
    }

    private companion object {
        const val LOCAL = "https://localhost:8443"
    }
}
