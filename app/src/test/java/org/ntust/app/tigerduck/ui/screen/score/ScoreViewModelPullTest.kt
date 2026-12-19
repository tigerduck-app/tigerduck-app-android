@file:OptIn(ExperimentalCoroutinesApi::class)

package org.ntust.app.tigerduck.ui.screen.score

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.ntust.app.tigerduck.data.model.ScoreReport
import org.ntust.app.tigerduck.mail.MainDispatcherRule
import org.ntust.app.tigerduck.ui.component.ServerStatusTracker
import org.ntust.app.tigerduck.util.testSession

/**
 * A pull on the score page lasts until the transcript refresh it starts ends (tigerduck-app#1197,
 * #1198): the page is refreshing from the moment the pull lets go, which the pull and the dot follow
 * as a state, so a second pull meanwhile says a refresh runs rather than fill the ring again.
 */
class ScoreViewModelPullTest {
    // A dispatcher that runs nothing until asked, so nothing the pull starts can pass for done.
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())

    private val scheduler get() = main.dispatcher.scheduler

    private var held: CompletableDeferred<Unit>? = null
    private var fetches = 0

    @After
    fun tearDown() = ServerStatusTracker.reset()

    private fun viewModel() = ScoreViewModel(
        authState = MutableStateFlow(true),
        accountChanges = MutableStateFlow(true),
        storedStudentId = { STUDENT },
        storedPassword = { "not-a-password" },
        cachedSnapshot = { null },
        fetchReport = { _, _, _ ->
            fetches++
            held?.await()
            ScoreReport.EMPTY.copy(student = STUDENT)
        },
        isOnline = { true },
        session = testSession(),
        strings = { "string $it" },
        rosterCourses = { emptyList() },
        recordStatus = { _, _ -> },
    )

    @Test
    fun `a pull is refreshing from its release until the transcript answers`() {
        val vm = viewModel()
        scheduler.advanceUntilIdle()
        val gate = CompletableDeferred<Unit>().also { held = it }

        vm.triggerRefresh()
        assertTrue("refreshing as the pull lets go", vm.isRefreshing.value)

        scheduler.runCurrent()
        assertTrue("refreshing while the school is asked", vm.isRefreshing.value)

        gate.complete(Unit)
        scheduler.advanceUntilIdle()
        assertFalse(vm.isRefreshing.value)
    }

    @Test
    fun `a second pull while the first runs asks the school nothing more`() {
        val vm = viewModel()
        scheduler.advanceUntilIdle()
        val gate = CompletableDeferred<Unit>().also { held = it }
        val before = fetches

        vm.triggerRefresh()
        vm.triggerRefresh()
        scheduler.runCurrent()
        gate.complete(Unit)
        scheduler.advanceUntilIdle()

        assertEquals(before + 1, fetches)
    }

    private companion object {
        const val STUDENT = "TEST00001"
    }
}
