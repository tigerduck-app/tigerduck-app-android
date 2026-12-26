package org.ntust.app.tigerduck.ui.screen.settings

import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.sync.SyncCategory
import org.ntust.app.tigerduck.sync.SyncPolicies
import org.ntust.app.tigerduck.util.JvmContext

/**
 * A flip of a sync switch marks what starts to sync again with it for the re-enable check, before
 * the switch is stored, and sends the switches (iOS SyncSwitches.set).
 */
class SyncSwitchesTest {

    private val prefs = AppPreferences(JvmContext())
    private val events = mutableListOf<String>()
    private val switches = SyncSwitches(
        policies = SyncPolicies(prefs),
        mark = { events += "mark ${it.stored}, table ${prefs.syncCourses}" },
        check = { events += "check" },
        send = { events += "send"; Job().apply { complete() } },
    )

    @Test
    fun `the class table back on marks what comes back with it, before anything syncs`() {
        prefs.syncCourses = false

        switches.set(SyncCategory.COURSES, true)

        val marked = SyncPolicies(prefs).current.switchedOn.map { "mark ${it.stored}, table false" }
        assertEquals(marked + "send" + "check", events)
        assertTrue("mark assignments, table false" in marked)
        assertTrue(prefs.syncCourses)
    }

    @Test
    fun `assignments the student had turned off stay off when the class table comes back`() {
        prefs.syncCourses = false
        prefs.syncAssignments = false

        switches.set(SyncCategory.COURSES, true)

        assertFalse(events.any { "assignments" in it })
        assertFalse(SyncCategory.ASSIGNMENTS in SyncPolicies(prefs).current.switchedOn)
    }

    @Test
    fun `assignments back on are marked, sent and checked, in that order`() {
        prefs.syncAssignments = false

        switches.set(SyncCategory.ASSIGNMENTS, true)

        assertEquals(listOf("mark assignments, table true", "send", "check"), events)
        assertTrue(prefs.syncAssignments)
    }

    @Test
    fun `turning a switch off, or on while it is on, marks nothing`() {
        switches.set(SyncCategory.ASSIGNMENTS, false)
        assertEquals(listOf("send"), events)
        prefs.syncAssignments = true
        events.clear()

        switches.set(SyncCategory.ASSIGNMENTS, true)
        assertEquals(listOf("send"), events)
    }

    @Test
    fun `TigerSync coming on marks what syncs with it, and nothing under a class table that is off`() {
        switches.tigerSyncComesOn()
        assertEquals(SyncPolicies(prefs).current.switchedOn.size + 1, events.size)
        assertEquals("check", events.last())

        events.clear()
        prefs.syncCourses = false
        switches.tigerSyncComesOn()
        assertEquals(listOf("check"), events)
    }
}
