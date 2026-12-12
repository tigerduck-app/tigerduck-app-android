package org.ntust.app.tigerduck.sync

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.sync.SyncCategory.ASSIGNMENTS
import org.ntust.app.tigerduck.sync.SyncCategory.COURSES
import org.ntust.app.tigerduck.util.JvmContext

/** [changes]: a reading of the switches as it is collected, and another after each write to them. */
@OptIn(ExperimentalCoroutinesApi::class)
class SyncPolicyChangesTest {

    private val context = JvmContext()
    private val prefs = AppPreferences(context)
    private val policies = SyncPolicies(prefs)
    private val every = SyncCategory.entries.toSet()

    @Test
    fun `the switches are read as the changes are collected and again after each write`() = runTest {
        val seen = mutableListOf<Set<SyncCategory>>()
        val watching = launch(UnconfinedTestDispatcher(testScheduler)) { policies.changes(context).collect { seen += it.switchedOn } }

        prefs.syncCourses = false
        prefs.syncAssignments = false
        watching.cancel()
        prefs.syncCourses = true

        assertEquals(every, seen.first())
        assertEquals("the last write, and nothing once collecting stopped", every - COURSES - ASSIGNMENTS, seen.last())
    }
}
