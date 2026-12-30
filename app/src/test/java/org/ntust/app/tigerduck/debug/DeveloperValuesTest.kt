package org.ntust.app.tigerduck.debug

import android.app.Application
import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.browser.BrowserAllowlistStore
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.mail.MailDevServerSettings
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

    private val files = listOf(
        "debug_moodle", "school_mail_dev_server", "debug_clock", "debug_home_snow", "debug_outside_apps", "tigerduck_browser_allowlist",
    )

    private fun onDisk(file: String) = File(context.dataDir, "shared_prefs/$file.xml").exists()

    private fun setEverything() {
        LocalMoodleStore.save(context, MoodleSite.LocalMoodle.of("https://10.0.2.2:8443", "token", null))
        SharedPrefsMailDevServerStore(context).settings = MailDevServerSettings(enabled = true)
        DebugClockPrefsStore(context).save(ClockOverride(instantMillis = 1, frozen = true, savedAtRealMillis = 1))
        HomeSnowOverride.set(context, true)
        PretendMissingApps.init(context)
        PretendMissingApps.setMissing(OutsideApp.BROWSER, true)
        BrowserAllowlistStore(context, debug = true).setAllowEverySite(true)
        prefs.disableScreenCaptureProtection = true
        // Lets the writes reach the disk, as they have when another build starts.
        for (file in files) context.getSharedPreferences(file, Context.MODE_PRIVATE).edit().commit()
        for (file in files) assertTrue(file, context.getSharedPreferences(file, Context.MODE_PRIVATE).all.isNotEmpty())
    }

    @After
    fun tearDown() {
        HomeSnowOverride.set(context, false)
        PretendMissingApps.setMissing(OutsideApp.BROWSER, false)
    }

    @Test
    fun `a release build puts every value back to its default, off the disk too`() {
        setEverything()
        for (file in files) assertTrue(file, onDisk(file))

        DeveloperValues.clearOnRelease(context, prefs, debug = false)

        for (file in files) {
            assertTrue(file, context.getSharedPreferences(file, Context.MODE_PRIVATE).all.isEmpty())
            assertFalse(file, onDisk(file))
        }
        assertNull(LocalMoodleStore.load(context))
        assertFalse(SharedPrefsMailDevServerStore(context).settings.enabled)
        assertFalse(prefs.disableScreenCaptureProtection)
    }

    @Test
    fun `a debug build keeps them`() {
        setEverything()

        DeveloperValues.clearOnRelease(context, prefs, debug = true)

        for (file in files) assertTrue(file, onDisk(file))
        assertTrue(prefs.disableScreenCaptureProtection)
    }

    @Test
    fun `the API endpoint and the demo account stay, as every build has them`() {
        prefs.announcementApiBaseUrlOverride = "https://tigerduck.example/v3"
        DebugFixtureStore(context).demoMode = true

        DeveloperValues.clearOnRelease(context, prefs, debug = false)

        assertEquals("https://tigerduck.example/v3", prefs.announcementApiBaseUrlOverride)
        assertTrue(DebugFixtureStore(context).demoMode)
    }
}
