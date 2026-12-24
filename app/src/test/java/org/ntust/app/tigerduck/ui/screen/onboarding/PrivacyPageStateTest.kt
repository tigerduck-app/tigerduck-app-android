package org.ntust.app.tigerduck.ui.screen.onboarding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.finishedCurrentOnboarding
import org.ntust.app.tigerduck.util.JvmContext
import java.io.File

/** Who is shown the privacy page again, and how often (#877). */
class PrivacyPageStateTest {

    private val prefs = AppPreferences(JvmContext())
    private var mayShow = true

    /** A process start of a build whose page is at [version]. */
    private fun start(version: Int = 1) = PrivacyPageState(prefs, version) { mayShow }

    /** As 4.1.1 leaves it: the wizard done, no version of the page kept. */
    private fun onboardedBefore() {
        prefs.hasCompletedOnboarding = true
        prefs.onboardingVersion = AppPreferences.ONBOARDING_VERSION
    }

    @Test
    fun `a student onboarded before is asked once, and again only when the page changes`() {
        onboardedBefore()
        val page = start()
        assertTrue(page.isDue)

        page.agree()
        assertFalse(page.isDue)
        assertFalse("the next start, or an update that left the page alone", start().isDue)

        assertTrue("a later policy change", start(version = 2).isDue)
        start(version = 2).agree()
        assertFalse(start(version = 2).isDue)
    }

    @Test
    fun `Later closes it until the next start and keeps nothing`() {
        onboardedBefore()
        val page = start()
        page.postpone()

        assertFalse(page.isDue)
        assertEquals(0, prefs.privacyPageVersion)
        assertTrue(start().isDue)
    }

    @Test
    fun `a page that never changed for this build is shown to no one`() {
        onboardedBefore()
        assertFalse(start(version = 0).isDue)
    }

    /** AppState hands in that the wizard is done and this is not the demo. */
    @Test
    fun `it waits for its turn`() {
        mayShow = false
        val page = start()
        assertFalse(page.isDue)
        page.agree()
        mayShow = true
        assertFalse("the wizard's own page counts", page.isDue)
    }

    @Test
    fun `a downgrade does not forget the newer page`() {
        start(version = 3).agree()
        start(version = 2).agree()
        assertEquals(3, prefs.privacyPageVersion)
        assertFalse(start(version = 3).isDue)
    }

    @Test
    fun `a full reset asks again, as a fresh install does`() {
        val page = start()
        page.agree()
        prefs.privacyPageVersion = 0
        page.reload()
        assertTrue(page.isDue)
    }

    /** What waits for the wizard, crash reports first (CrashReports), goes on as it did while this page waits. */
    @Test
    fun `the page due or put off leaves the wizard finished`() {
        onboardedBefore()
        val page = start()
        assertTrue(page.isDue && prefs.finishedCurrentOnboarding)
        page.postpone()
        assertTrue(prefs.finishedCurrentOnboarding)
    }

    /** AppState and the Activity take the app's whole graph, so their use of it is read from the source. */
    @Test
    fun `the start shows one page at a time`() {
        fun source(rel: String) = "src/main/java/org/ntust/app/tigerduck/$rel".let { path ->
            listOf(File(path), File("app/$path")).first { it.isFile }.readText()
        }
        val appState = source("ui/AppState.kt")
        assertTrue("PrivacyPageState(prefs) { !showOnboarding && !demoMode }" in appState)
        assertTrue("get() = showOnboarding || privacyPage.isDue" in appState)
        val completed = appState.substringAfter("fun completeOnboarding()").substringBefore("\n    }\n")
        assertTrue("the wizard's end keeps the version its page showed", "privacyPage.agree()" in completed)
        assertTrue("a full reset forgets it", "privacyPage.reload()" in appState.substringAfter("fun performFullReset()"))
        val activity = source("MainActivity.kt")
        // What UpdatePrompts does with it is PrivacyPageAgainTest's.
        assertTrue("the prompts that wait come after", "UpdatePrompts(updateNeed, setupPageShowing = appState.showsSetupPage)" in activity)
        assertTrue("and so does the system's notification prompt", "if (appState.showsSetupPage) return" in activity)
        // When it is asked after the page is NotificationAskAfterPrivacyPageTest's; the permission and mute checks are one.
        assertTrue("which the page's close asks", "NotificationAskAfterPrivacyPage(appState.privacyPage, othersAsking, ::requestNotificationPermissionIfNeeded)" in activity)
        assertTrue("nothing owed by the wizard's page", completed.indexOf("privacyPage.agree()") < completed.indexOf("hasCompletedOnboarding = true"))
    }
}
