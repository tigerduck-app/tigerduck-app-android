@file:OptIn(ExperimentalCoroutinesApi::class)

package org.ntust.app.tigerduck.ui.screen.home

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Test
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.ui.screen.home.AssignmentOverrideReconciler.STATUS_COMPLETED
import org.ntust.app.tigerduck.ui.screen.home.AssignmentOverrideReconciler.STATUS_IGNORED
import org.ntust.app.tigerduck.ui.screen.home.AssignmentOverrideReconciler.STATUS_NONE
import org.ntust.app.tigerduck.util.testSignIn
import java.util.Date

/**
 * Home's one path for an assignment's own mark (tigerduck-app-android#930): a tap, from a swipe or
 * the row's menu, shown at once, saved, and sent to the backend.
 */
class HomeMarkWritesTest {

    private val ignored = MutableStateFlow<Set<String>>(emptySet())
    private val completed = MutableStateFlow<Set<String>>(emptySet())
    private val pending = mutableSetOf<String>()
    private val saves = Channel<Triple<String, String, SignIn>>(Channel.UNLIMITED)
    private val sent = mutableListOf<Pair<String, String>>()
    private var writesTold = 0
    private val signIn = testSignIn()

    private val writes = HomeMarkWrites(
        ignored = ignored,
        completed = completed,
        pending = pending,
        saves = saves,
        send = { id, status, _ -> sent += id to status },
        scope = TestScope(UnconfinedTestDispatcher()),
        afterWrite = { writesTold++ },
    )

    private fun assignment(id: String, submitted: Boolean = false) = Assignment(
        assignmentId = id,
        courseNo = "CS1001",
        courseName = "Calculus",
        title = "Homework $id",
        dueDate = Date(0),
        isCompleted = submitted,
    )

    private fun saved(): List<Pair<String, String>> = generateSequence { saves.tryReceive().getOrNull() }
        .map { (id, status, _) -> id to status }.toList()

    @Test
    fun `ignoring clears a mark done, and the later action wins`() {
        completed.value = setOf("1")

        writes.toggle(assignment("1"), STATUS_IGNORED, signIn)

        assertEquals(setOf("1"), ignored.value)
        assertEquals(emptySet<String>(), completed.value)
        assertEquals(listOf("1" to STATUS_IGNORED), saved())
        assertEquals(listOf("1" to STATUS_IGNORED), sent)
        assertEquals(1, writesTold)
        assertEquals("let go once the send is done", emptySet<String>(), pending)
    }

    @Test
    fun `marking done clears an ignore`() {
        ignored.value = setOf("1")

        writes.toggle(assignment("1"), STATUS_COMPLETED, signIn)

        assertEquals(emptySet<String>(), ignored.value)
        assertEquals(setOf("1"), completed.value)
        assertEquals(listOf("1" to STATUS_COMPLETED), sent)
    }

    @Test
    fun `a mark tapped again is cleared`() {
        ignored.value = setOf("1")

        writes.toggle(assignment("1"), STATUS_IGNORED, signIn)

        assertEquals(emptySet<String>(), ignored.value)
        assertEquals(listOf("1" to STATUS_NONE), sent)
    }

    @Test
    fun `a submitted assignment is neither ignored nor marked done`() {
        writes.toggle(assignment("1", submitted = true), STATUS_IGNORED, signIn)
        writes.toggle(assignment("1", submitted = true), STATUS_COMPLETED, signIn)

        assertEquals(emptySet<String>(), ignored.value)
        assertEquals(emptySet<String>(), completed.value)
        assertEquals(emptyList<Pair<String, String>>(), saved())
        assertEquals(emptyList<Pair<String, String>>(), sent)
        assertEquals(0, writesTold)
    }

    @Test
    fun `a mark a submitted assignment still holds can be cleared`() {
        completed.value = setOf("1")

        writes.toggle(assignment("1", submitted = true), STATUS_COMPLETED, signIn)

        assertEquals(emptySet<String>(), completed.value)
        assertEquals(listOf("1" to STATUS_NONE), sent)
    }
}
