@file:OptIn(ExperimentalCoroutinesApi::class)

package org.ntust.app.tigerduck.network

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Test
import org.ntust.app.tigerduck.academic.AcademicCalendarStore
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.model.CourseGrade
import org.ntust.app.tigerduck.data.model.ScoreReport
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.JvmContext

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

    private fun TestScope.service() = NtustScoreService(
        dataCache = cache,
        isSignedInAs = { true },
        download = { _, _ -> downloads++; answer.await() },
        scope = backgroundScope,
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

    private companion object {
        const val STUDENT = "TEST00001"
    }
}
