package org.ntust.app.tigerduck.network

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.ntust.app.tigerduck.academic.AcademicCalendarStore
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.model.CourseGrade
import org.ntust.app.tigerduck.data.model.ScoreReport
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.JvmContext
import java.util.concurrent.atomic.AtomicInteger

/**
 * One transcript request at a time per student (#882): the class table's fetch, the warm of its
 * other terms and the score page each ask the score system, and a pull ends every retry's wait at
 * once, so a request asked for while another is out joins it rather than going beside it.
 */
class NtustScoreServiceSharedTest {

    private val context = JvmContext()
    private val cache = DataCache(context, AcademicCalendarStore(context, OkHttpClient(), AppPreferences(context)))
    private val series = SignInSeries()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val downloads = AtomicInteger()
    private var answer = CompletableDeferred<ScoreReport>()

    private val service = NtustScoreService(
        dataCache = cache,
        isSignedInAs = { true },
        download = { _, _ -> downloads.incrementAndGet(); answer.await() },
        scope = scope,
    )

    private val report = ScoreReport.EMPTY.copy(
        student = STUDENT,
        courses = listOf(CourseGrade(term = "1141", code = "XA0000001", name = "Made up")),
    )

    @After
    fun tearDown() = scope.cancel()

    /** Real time: the service fetches on the IO dispatcher. */
    private fun waitFor(condition: () -> Boolean) {
        val until = System.currentTimeMillis() + 2_000
        while (!condition() && System.currentTimeMillis() < until) Thread.sleep(10)
    }

    @Test
    fun `a request while another is out joins it, so the score system is asked once`() = runBlocking {
        val first = async(Dispatchers.Default) { service.fetchScoreReport(STUDENT, "not-a-password", series.current, forceRefresh = true) }
        val second = async(Dispatchers.Default) { service.fetchScoreReport(STUDENT, "not-a-password", series.current, forceRefresh = true) }
        waitFor { downloads.get() >= 1 }
        // Time for a second request to go out, were it to go beside the first.
        Thread.sleep(300)

        answer.complete(report)

        assertEquals(report, first.await())
        assertEquals(report, second.await())
        assertEquals(1, downloads.get())
    }

    @Test
    fun `once it has landed, the next forced refresh asks again`() = runBlocking {
        answer.complete(report)
        service.fetchScoreReport(STUDENT, "not-a-password", series.current, forceRefresh = true)

        service.fetchScoreReport(STUDENT, "not-a-password", series.current, forceRefresh = true)

        assertEquals(2, downloads.get())
    }

    private companion object {
        const val STUDENT = "TEST00001"
    }
}
