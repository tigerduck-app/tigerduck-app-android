@file:OptIn(ExperimentalCoroutinesApi::class)

package org.ntust.app.tigerduck.network

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.academic.AcademicCalendarStore
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.model.CourseGrade
import org.ntust.app.tigerduck.data.model.ScoreReport
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.JvmContext
import org.ntust.app.tigerduck.auth.InMemoryStoredPasswordLatch
import org.ntust.app.tigerduck.auth.PasswordSentFailure
import org.ntust.app.tigerduck.auth.postAutomatically
import org.ntust.app.tigerduck.ui.component.ServerKind
import org.ntust.app.tigerduck.ui.component.retryingTransient
import java.net.SocketTimeoutException

/**
 * One transcript request at a time per sign-in (#882): the class table's fetch, the warm of its
 * other terms and the score page each ask the score system, and a pull ends every retry's wait at
 * once, so a request asked for while another is out joins it rather than going beside it. A
 * later sign-in never joins a download an earlier one started.
 */
class NtustScoreServiceSharedTest {

    private val context = JvmContext()
    private val cache = DataCache(context, AcademicCalendarStore(context, OkHttpClient(), AppPreferences(context)))
    private val series = SignInSeries()
    private var downloads = 0
    private val answer = CompletableDeferred<ScoreReport>()

    /** As the app's own scope is, a supervisor: a download that fails is its callers', not the scope's. */
    private fun TestScope.shared() = CoroutineScope(backgroundScope.coroutineContext + SupervisorJob(backgroundScope.coroutineContext[Job]))

    private fun TestScope.service() = NtustScoreService(
        dataCache = cache,
        isSignedInAs = { true },
        download = { _, _ -> downloads++; answer.await() },
        scope = shared(),
        io = StandardTestDispatcher(testScheduler),
    )

    private val report = ScoreReport.EMPTY.copy(
        student = STUDENT,
        courses = listOf(CourseGrade(term = "1141", code = "XA0000001", name = "Made up")),
    )

    @Test
    fun `a request while another is out joins it, so the score system is asked once`() = runTest {
        val service = service()
        val first = async { service.fetchScoreReport(STUDENT, "not-a-password", series.current, forceRefresh = true) }
        val second = async { service.fetchScoreReport(STUDENT, "not-a-password", series.current, forceRefresh = true) }
        runCurrent()

        answer.complete(report)

        assertEquals(report, first.await())
        assertEquals(report, second.await())
        assertEquals(1, downloads)
    }

    @Test
    fun `once it has landed, the next forced refresh asks again`() = runTest {
        val service = service()
        answer.complete(report)
        service.fetchScoreReport(STUDENT, "not-a-password", series.current, forceRefresh = true)

        service.fetchScoreReport(STUDENT, "not-a-password", series.current, forceRefresh = true)

        assertEquals(2, downloads)
    }

    @Test
    fun `a sign-in after a sign-out does not join the download the one before it started`() = runTest {
        val service = service()
        val before = async { service.fetchScoreReport(STUDENT, "not-a-password", series.current, forceRefresh = true) }
        runCurrent()
        series.end()
        series.open()

        val after = async { service.fetchScoreReport(STUDENT, "not-a-password", series.current, forceRefresh = true) }
        runCurrent()
        answer.complete(report)
        before.await()
        after.await()

        assertEquals(2, downloads)
    }

    @Test
    fun `a sign-out cancels a shared download before its next request`() = runTest {
        val requests = mutableListOf<String>()
        val gate = CompletableDeferred<Unit>()
        val service = NtustScoreService(
            dataCache = cache,
            isSignedInAs = { true },
            download = { _, _ ->
                requests += "SSO"
                gate.await()
                requests += "DisplayAll"
                report
            },
            scope = shared(),
            io = StandardTestDispatcher(testScheduler),
        )
        val fetch = async { runCatching { service.fetchScoreReport(STUDENT, "not-a-password", series.current, forceRefresh = true) } }
        runCurrent()

        service.cancelSharedFetches()
        gate.complete(Unit)
        runCurrent()

        assertEquals("nothing goes out under whoever signs in next", listOf("SSO"), requests)
        assertTrue(fetch.await().exceptionOrNull() is kotlinx.coroutines.CancellationException)
    }

    @Test
    fun `a transcript attempt that posted the password is the last, whatever fails after`() = runTest {
        val latch = InMemoryStoredPasswordLatch()
        var posts = 0
        var attempts = 0
        val service = NtustScoreService(
            dataCache = cache,
            isSignedInAs = { true },
            download = { id, password ->
                attempts++
                // A cold session: the sign-in posts the password, and SSO takes it.
                latch.postAutomatically(latch.generation, id, checkNotNull(password), { IllegalStateException() }, { IllegalStateException() }) { posts++ }
                throw SocketTimeoutException("DisplayAll timed out")
            },
            scope = shared(),
            io = StandardTestDispatcher(testScheduler),
        )

        val failure = runCatching {
            retryingTransient(ServerKind.SCORE_SYSTEM) {
                service.fetchScoreReport(STUDENT, "not-a-password", series.current, forceRefresh = true)
            }
        }.exceptionOrNull()

        assertEquals(1, attempts)
        assertEquals("the school saw the password once", 1, posts)
        assertTrue("$failure", failure is PasswordSentFailure)
        assertEquals(0L, currentTime)
    }

    private companion object {
        const val STUDENT = "TEST00001"
    }
}
