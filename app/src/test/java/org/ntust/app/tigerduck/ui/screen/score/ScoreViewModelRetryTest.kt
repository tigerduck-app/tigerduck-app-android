@file:OptIn(ExperimentalCoroutinesApi::class)

package org.ntust.app.tigerduck.ui.screen.score

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.CourseGrade
import org.ntust.app.tigerduck.data.model.ScoreReport
import org.ntust.app.tigerduck.mail.MainDispatcherRule
import org.ntust.app.tigerduck.network.NtustScoreError
import org.ntust.app.tigerduck.network.SsoLoginError
import org.ntust.app.tigerduck.ui.component.RetryWaits
import org.ntust.app.tigerduck.ui.component.ServerKind
import org.ntust.app.tigerduck.ui.component.ServerStatus
import org.ntust.app.tigerduck.ui.component.ServerStatusTracker
import org.ntust.app.tigerduck.util.testSession
import java.net.SocketTimeoutException

/**
 * The score system's request, asked again after 1 s, 3 s and 5 s while it fails for a moment, with
 * the page refreshing the whole time and its status recorded once, after the last attempt (#882).
 */
class ScoreViewModelRetryTest {
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())

    private val scheduler get() = main.dispatcher.scheduler

    private val recorded = mutableListOf<Pair<ServerKind, ServerStatus>>()
    private val attemptsAt = mutableListOf<Long>()
    private var online = true
    private var look: () -> Unit = {}

    /** How many times the school fails before it answers, and with what. */
    private var failures = 0
    private var failure: () -> Exception = { SocketTimeoutException("timeout") }

    @After
    fun tearDown() = ServerStatusTracker.reset()

    /** Whether each fetch was to pass the day-long cache. */
    private val forced = mutableListOf<Boolean>()
    private val networkReturns = MutableSharedFlow<Unit>()

    /** How far the clock that times the looks for a network runs ahead, as on a phone slow to answer. */
    private var slowness = 0L

    private fun viewModel() = ScoreViewModel(
        authState = MutableStateFlow(true),
        accountChanges = MutableStateFlow(true),
        storedStudentId = { STUDENT },
        storedPassword = { "not-a-password" },
        cachedSnapshot = { null },
        fetchReport = { _, _, force ->
            forced += force
            attemptsAt += scheduler.currentTime
            if (attemptsAt.size <= failures) throw failure()
            ScoreReport.EMPTY.copy(student = STUDENT, courses = listOf(CourseGrade(term = "1141", code = "CS1001301", name = "Course")))
        },
        isOnline = { online.also { look() } },
        session = testSession(),
        strings = { "string $it" },
        rosterCourses = { emptyList() },
        recordStatus = { server, status -> recorded += server to status },
        networkReturns = networkReturns,
        waitClock = { scheduler.currentTime + slowness },
    )

    @Test
    fun `a transcript that fails for a moment is asked again and recorded once, as OK`() {
        failures = 2
        val vm = viewModel()

        scheduler.runCurrent()
        assertTrue("the page shows it is refreshing through the wait", vm.isRefreshing.value)
        assertEquals(emptyList<Pair<ServerKind, ServerStatus>>(), recorded)

        scheduler.advanceUntilIdle()

        assertEquals(listOf(0L, 1_000L, 4_000L), attemptsAt)
        assertEquals(listOf(ServerKind.SCORE_SYSTEM to ServerStatus.OK), recorded)
        assertEquals(STUDENT, vm.report.value.student)
        assertFalse(vm.isRefreshing.value)
    }

    @Test
    fun `still failing after the last retry, it is recorded as failed, once`() {
        failures = Int.MAX_VALUE
        val vm = viewModel()

        scheduler.advanceUntilIdle()

        assertEquals(listOf(0L, 1_000L, 4_000L, 9_000L), attemptsAt)
        assertEquals(listOf(ServerKind.SCORE_SYSTEM to ServerStatus.FAILED), recorded)
        assertFalse(vm.isRefreshing.value)
    }

    @Test
    fun `a failure is said in the app's words, never in its own`() {
        failures = Int.MAX_VALUE
        val timedOut = viewModel()
        scheduler.advanceUntilIdle()
        assertEquals("string ${R.string.error_network_unavailable}", timedOut.errorMessage.value)

        failure = { IllegalStateException("GET https://school.example failed") }
        val broken = viewModel()
        scheduler.advanceUntilIdle()
        assertEquals("string ${R.string.score_error_load_failed}", broken.errorMessage.value)
    }

    @Test
    fun `a sign-in the school sent back to SSO is failed at once and never asked again`() {
        failures = Int.MAX_VALUE
        failure = { NtustScoreError.RedirectedToSSO() }
        viewModel()

        scheduler.advanceUntilIdle()

        assertEquals(listOf(0L), attemptsAt)
        assertEquals(listOf(ServerKind.SCORE_SYSTEM to ServerStatus.FAILED), recorded)
    }

    @Test
    fun `a rejected password is failed at once and not sent again`() {
        failures = Int.MAX_VALUE
        failure = { SsoLoginError.LoginFailed("wrong password") }
        viewModel()

        scheduler.advanceUntilIdle()

        assertEquals(listOf(0L), attemptsAt)
        assertEquals(listOf(ServerKind.SCORE_SYSTEM to ServerStatus.FAILED), recorded)
    }

    @Test
    fun `a pull during a wait asks again at once, with no second request beside it`() {
        failures = 1
        val vm = viewModel()
        scheduler.advanceTimeBy(500)
        assertEquals(listOf(0L), attemptsAt)

        // What a pull does: TigerPullToRefresh ends the waits, then asks the page to refresh.
        RetryWaits.hurry()
        vm.triggerRefresh()
        scheduler.advanceUntilIdle()

        assertEquals(listOf(0L, 500L), attemptsAt)
        assertEquals(listOf(ServerKind.SCORE_SYSTEM to ServerStatus.OK), recorded)
    }

    @Test
    fun `offline, it looks again after each wait and says so only when the network never came`() {
        online = false
        val vm = viewModel()
        val events = mutableListOf<Unit>()
        val collector = CoroutineScope(main.dispatcher).launch { vm.noNetworkEvent.collect { events += it } }

        scheduler.advanceTimeBy(8_000)
        assertTrue(vm.isRefreshing.value)
        assertEquals(emptyList<Unit>(), events)

        scheduler.advanceUntilIdle()
        assertEquals(1, events.size)
        assertEquals(emptyList<Long>(), attemptsAt)
        assertFalse(vm.isRefreshing.value)
        collector.cancel()
    }

    @Test
    fun `a network that comes back during the waits goes on to the refresh`() {
        online = false
        val vm = viewModel()
        scheduler.advanceTimeBy(2_000)

        online = true
        scheduler.advanceUntilIdle()

        assertEquals(listOf(4_000L), attemptsAt)
        assertEquals(STUDENT, vm.report.value.student)
    }

    /** The scheduler's clock alone in these tests: a real one made a slow machine's wait shorter. */
    @Test
    fun `the time a look for the network takes comes off the wait after it`() {
        online = false
        look = { slowness += 400 }
        viewModel()
        scheduler.advanceTimeBy(500)

        online = true
        scheduler.advanceUntilIdle()

        assertEquals(listOf(600L), attemptsAt)
    }

    /** The page fetches at launch and on a pull alone: an offline launch used to leave it empty until a pull (tigerduck-app#1249). */
    @Test
    fun `scores that found no network are fetched once it is back, saying no network once`() {
        online = false
        val vm = viewModel()
        val events = mutableListOf<Unit>()
        val collector = CoroutineScope(main.dispatcher).launch { vm.noNetworkEvent.collect { events += it } }
        scheduler.advanceUntilIdle()
        fun back() = CoroutineScope(main.dispatcher).launch { networkReturns.emit(Unit) }.also { scheduler.advanceUntilIdle() }

        back()
        assertEquals("still offline: nothing asked, nothing said again", 0 to 1, attemptsAt.size to events.size)

        online = true
        back()
        back()

        assertEquals(1, attemptsAt.size)
        assertEquals(STUDENT, vm.report.value.student)
        assertEquals(1, events.size)
        collector.cancel()
    }

    /** The day-long cache would answer it with the grades from before the pull. */
    @Test
    fun `a pull that found no network passes the cache once it is back`() {
        val vm = viewModel()
        scheduler.advanceUntilIdle()
        online = false
        vm.triggerRefresh()
        scheduler.advanceUntilIdle()

        online = true
        CoroutineScope(main.dispatcher).launch { networkReturns.emit(Unit) }
        scheduler.advanceUntilIdle()

        assertEquals("the launch, then the pull", listOf(false, true), forced)
    }

    private companion object {
        const val STUDENT = "TEST00001"
    }
}
