package org.ntust.app.tigerduck.ui.screen.home

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.map
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.model.AssignmentFilter
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The tab Home's assignment list shows, as the user picks it and as Home falls back from it. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class HomeAssignmentTabsTest {

    private val prefs = AppPreferences(RuntimeEnvironment.getApplication())

    /**
     * A pull has just taken the last ignore away, and the user taps 已忽略 before it leaves the
     * screen. Home orders its list as soon as the tab is published, here inline as the main thread
     * may: 已忽略 has nothing. The tap is the user's pick all the same, live and saved alike, and
     * pinned for the visit, never 未完成 on screen and 已忽略 saved.
     */
    @Test
    fun `a tap on 已忽略 as it empties picks it, live and saved alike`() {
        prefs.homeAssignmentFilter = AssignmentFilter.INCOMPLETE
        val tabs = HomeAssignmentTabs(prefs)
        val inline = CoroutineScope(Dispatchers.Unconfined)
        try {
            tabs.follow(tabs.filter.map { ShownAssignments(hasIgnored = false) }, inline)

            tabs.select(AssignmentFilter.IGNORED)

            assertEquals(AssignmentFilter.IGNORED, tabs.filter.value)
            assertEquals(AssignmentFilter.IGNORED, prefs.homeAssignmentFilter)
            assertTrue(tabs.pinned.value)
        } finally {
            inline.cancel()
        }
    }
}
