package org.ntust.app.tigerduck.debug

import android.app.Application
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.auth.session.SignOutReason
import org.ntust.app.tigerduck.browser.BrowserAllowlistStore
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.mail.MailDevServerSettings
import org.ntust.app.tigerduck.mail.MailServerConfig
import org.ntust.app.tigerduck.mail.SharedPrefsMailDevServerStore
import org.ntust.app.tigerduck.network.moodle.LocalMoodleStore
import org.ntust.app.tigerduck.network.moodle.MoodleSite
import org.ntust.app.tigerduck.shared.clock.ClockOverride
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** What a debug build's Developer page left, as a release build installed over it clears it. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class DeveloperValuesTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val prefs = AppPreferences(context)
    private val signedOut = mutableListOf<SignOutReason>()

    private fun clear() = DeveloperValues.clear(context, prefs) {
        signedOut += it
        assertTrue("the servers are still named, should the process die here", named())
    }

    private fun named() = LocalMoodleStore.load(context) != null || SharedPrefsMailDevServerStore(context).settings.enabled

    private fun mailServer(settings: MailDevServerSettings) { SharedPrefsMailDevServerStore(context).settings = settings }

    private val testMail = MailDevServerSettings(
        enabled = true, domain = "mail.test",
        imap = MailServerConfig.NTUST.imap.copy(host = "10.0.2.2"), smtp = MailServerConfig.NTUST.smtp.copy(host = "10.0.2.2"),
    )

    @Test
    fun `every value goes back to its default, off the disk too`() {
        LocalMoodleStore.save(context, MoodleSite.LocalMoodle.of("https://10.0.2.2:8443", "token", null))
        mailServer(testMail)
        DebugClockPrefsStore(context).save(ClockOverride(instantMillis = 1, frozen = true, savedAtRealMillis = 1))
        HomeSnowOverride.set(context, true)
        PretendMissingApps.init(context)
        PretendMissingApps.setMissing(OutsideApp.BROWSER, true)
        BrowserAllowlistStore(context, debug = true).setAllowEverySite(true)
        prefs.disableScreenCaptureProtection = true

        clear()

        assertNull(LocalMoodleStore.load(context))
        assertFalse(SharedPrefsMailDevServerStore(context).settings.enabled)
        assertNull(DebugClockPrefsStore(context).load())
        assertFalse(BrowserAllowlistStore(context, debug = true).allowlist.value.allowEverySite)
        assertFalse(prefs.disableScreenCaptureProtection)
        for (file in DeveloperValues.FILES) {
            assertTrue(file, context.getSharedPreferences(file, Context.MODE_PRIVATE).all.isEmpty())
            assertFalse(file, File(context.dataDir, "shared_prefs/$file.xml").exists())
        }
    }

    @Test
    fun `an account on a developer's own server signs out, before its server is forgotten`() {
        LocalMoodleStore.save(context, MoodleSite.LocalMoodle.of("https://10.0.2.2:8443", "token", null))
        mailServer(testMail)

        clear()
        assertEquals(listOf(SignOutReason.SCHOOL, SignOutReason.MAIL), signedOut)

        clear()
        assertEquals("once", 2, signedOut.size)
    }

    @Test
    fun `an account on the school's servers stays signed in`() {
        mailServer(testMail.copy(enabled = false))
        HomeSnowOverride.set(context, true)

        clear()

        assertEquals(emptyList<SignOutReason>(), signedOut)
    }

    @Test
    fun `the API endpoint and the demo account stay, as every build has them`() {
        prefs.announcementApiBaseUrlOverride = "https://tigerduck.example/v3"
        DebugFixtureStore(context).demoMode = true

        clear()

        assertEquals("https://tigerduck.example/v3", prefs.announcementApiBaseUrlOverride)
        assertTrue(DebugFixtureStore(context).demoMode)
    }
}
