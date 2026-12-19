package org.ntust.app.tigerduck.ui.screen.home

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.map
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    /**
     * Pausing on 未完成 or 全部 reads nothing of 已忽略: only a chosen 已忽略 can fall back, so only
     * then does the pause scan the assignments for what 已忽略 has, as dev did. Either way the pin ends.
     */
    @Test
    fun `a pause reads what 已忽略 has only while 已忽略 is chosen`() {
        prefs.homeAssignmentFilter = AssignmentFilter.INCOMPLETE
        val tabs = HomeAssignmentTabs(prefs)
        var reads = 0

        tabs.onPaused { reads++; false }
        assertEquals("read on 未完成", 0, reads)

        // A visit to 已忽略, then 全部: the pause reads nothing, and still ends the pin.
        tabs.select(AssignmentFilter.IGNORED)
        tabs.select(AssignmentFilter.ALL)
        assertTrue(tabs.pinned.value)
        tabs.onPaused { reads++; false }
        assertEquals("read on 全部", 0, reads)
        assertFalse("the pin outlived the pause", tabs.pinned.value)

        tabs.select(AssignmentFilter.IGNORED)
        tabs.onPaused { reads++; false }
        assertEquals(1, reads)
        assertFalse(tabs.pinned.value)
        assertEquals(AssignmentFilter.INCOMPLETE, tabs.filter.value)
    }
}
