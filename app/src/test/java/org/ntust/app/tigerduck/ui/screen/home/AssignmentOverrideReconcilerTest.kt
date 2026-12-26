package org.ntust.app.tigerduck.ui.screen.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.ui.screen.home.AssignmentOverrideReconciler.STATUS_IGNORED
import org.ntust.app.tigerduck.ui.screen.home.AssignmentOverrideReconciler.STATUS_NONE

/**
 * These pin the rules that decide whether a user's 已忽略 tap
 * survives a sync. Every one of them is a way a tap could silently disappear
 * on a two-device account.
 */
class AssignmentOverrideReconcilerTest {

    // --- keeping this device's overrides after sync is turned back on ------

    @Test
    fun `keepLocal clears an override only the server has`() {
        // Left on the server, "3" and "4" read as another device's marks at
        // the next full sync and come back here. "4" is a done mark there.
        val sent = AssignmentOverrideReconciler.keepLocal(
            localIgnored = setOf("1", "2"),
            serverIgnored = setOf("1", "3", "4"),
            serverDone = setOf("4"),
        )
        assertEquals(
            mapOf("1" to STATUS_IGNORED, "2" to STATUS_IGNORED, "3" to STATUS_NONE, "4" to STATUS_NONE),
            sent,
        )
    }

    /** A released app that holds "1" as marked done would find "ignored" there, and ask which to keep. */
    @Test
    fun `keepLocal leaves a done mark the server has for one ignored here`() {
        val sent = AssignmentOverrideReconciler.keepLocal(
            localIgnored = setOf("1"),
            serverIgnored = setOf("1"),
            serverDone = setOf("1"),
        )
        assertEquals(emptyMap<String, String>(), sent)
    }

    @Test
    fun `keepLocal without the server's overrides sends only this device's`() {
        val sent = AssignmentOverrideReconciler.keepLocal(
            localIgnored = setOf("1"),
            serverIgnored = emptySet(),
            serverDone = emptySet(),
        )
        assertEquals(mapOf("1" to STATUS_IGNORED), sent)
    }

    // --- a sync's changes ---------------------------------------------------

    @Test
    fun `a sync changes only what one side alone ignores, and not what is held`() {
        val changes = AssignmentOverrideReconciler.changes(from = setOf("1", "2", "5"), to = setOf("2", "3", "4"))

        assertEquals(mapOf("1" to STATUS_NONE, "5" to STATUS_NONE, "3" to STATUS_IGNORED, "4" to STATUS_IGNORED), changes)
        assertEquals(
            setOf("2", "3", "5"),
            AssignmentOverrideReconciler.applied(setOf("1", "2", "5"), changes, held = setOf("4", "5")),
        )
    }

    @Test
    fun `overrides are held while the assignments re-enable conflict waits for the user`() {
        assertTrue(AssignmentOverrideReconciler.isHeldForReenable(setOf("assignments")))
        assertTrue(AssignmentOverrideReconciler.isHeldForReenable(setOf("courses", "assignments")))
    }

    @Test
    fun `overrides are not held for another category's re-enable conflict`() {
        assertFalse(AssignmentOverrideReconciler.isHeldForReenable(emptySet()))
        assertFalse(
            AssignmentOverrideReconciler.isHeldForReenable(setOf("courses", "course_colors", "course_names"))
        )
    }

    // --- the Assignments sync switch (tigerduck-app-android#188, #209) ---

    @Test
    fun `with the Assignments switch off a full sync leaves this device's marks alone`() {
        // Neither taking the server's marks nor sending this device's up as a
        // first sync: the switch keeps the two apart, as on iOS.
        assertEquals(
            "Assignments sync is off",
            AssignmentOverrideReconciler.reasonToLeaveMarks(syncsMarks = false, held = emptySet()),
        )
    }

    @Test
    fun `the assignments re-enable check leaves the marks alone too`() {
        assertEquals(
            "re-enable check pending",
            AssignmentOverrideReconciler.reasonToLeaveMarks(syncsMarks = true, held = setOf("assignments")),
        )
    }

    @Test
    fun `with the switch on and no check pending a full sync syncs the marks`() {
        assertEquals(
            null,
            AssignmentOverrideReconciler.reasonToLeaveMarks(syncsMarks = true, held = setOf("courses")),
        )
    }
}
