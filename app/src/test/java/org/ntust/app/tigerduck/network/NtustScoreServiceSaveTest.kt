package org.ntust.app.tigerduck.network

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.academic.AcademicCalendarStore
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.model.CourseGrade
import org.ntust.app.tigerduck.data.model.GradeStatus
import org.ntust.app.tigerduck.data.model.ScoreReport
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.JvmContext

/**
 * The transcript is kept on disk only for the account it was fetched for: the score system
 * takes seconds to answer, and a sign-out meanwhile wipes the departing student's files, which a
 * late save would put back. As iOS `NTUSTScoreService.fetchScoreReport`'s `persistGuard`.
 */
class NtustScoreServiceSaveTest {

    private val context = JvmContext()
    private val cache = DataCache(context, AcademicCalendarStore(context, OkHttpClient(), AppPreferences(context)))
    private var signedIn: String? = STUDENT
    private val answer = CompletableDeferred<ScoreReport>()
    private val series = SignInSeries()

    private val service = NtustScoreService(
        dataCache = cache,
        isSignedInAs = { it == signedIn },
        download = { _, _ -> answer.await() },
    )

    private val report = ScoreReport.EMPTY.copy(
        student = STUDENT,
        courses = listOf(CourseGrade(term = "1141", code = "XA0000001", name = "Made up")),
    )

    @Test
    fun `a report fetched for the account still signed in is kept`() = runTest {
        answer.complete(report)

        assertEquals(report, service.fetchScoreReport(STUDENT, "not-a-password", series.current))
        assertEquals(report, cache.loadScoreReport(STUDENT)?.report)
    }

    @Test
    fun `a report fetched for an account that signed out meanwhile is not kept`() = runTest {
        val fetch = async { service.fetchScoreReport(STUDENT, "not-a-password", series.current) }
        testScheduler.advanceUntilIdle()
        signedIn = null
        answer.complete(report)

        // The caller decides what to do with it; it is not on disk for the next account to find.
        assertEquals(report, fetch.await())
        assertNull(cache.loadScoreReport(STUDENT))
    }

    @Test
    fun `a report fetched while another account signed in is not kept under the first one`() = runTest {
        val fetch = async { service.fetchScoreReport(STUDENT, "not-a-password", series.current) }
        testScheduler.advanceUntilIdle()
        signedIn = "TEST00002"
        answer.complete(report)
        fetch.await()

        assertNull(cache.loadScoreReport(STUDENT))
        assertNull(cache.loadScoreReport("TEST00002"))
    }

    /**
     * The sign-in check and the save are two steps: a sign-out that wipes the data right after
     * the check passed must not leave the save free to put the departed student's transcript back.
     */
    @Test
    fun `a report whose account signed out between the check and the save is not kept`() = runTest {
        val wipingService = NtustScoreService(
            dataCache = cache,
            isSignedInAs = { studentId ->
                val stillSignedIn = studentId == signedIn
                // The sign-out lands on another thread just after the check read the credentials.
                series.end()
                runBlocking { cache.clearAllUserData() }
                signedIn = null
                stillSignedIn
            },
            download = { _, _ -> report },
        )

        assertEquals(report, wipingService.fetchScoreReport(STUDENT, "not-a-password", series.current))
        assertNull(cache.loadScoreReport(STUDENT))
    }

    @Test
    fun `an empty page is no report, and nothing is kept`() = runTest {
        answer.complete(ScoreReport.EMPTY)

        val failure = runCatching { service.fetchScoreReport(STUDENT, "not-a-password", series.current) }.exceptionOrNull()
        assertTrue(failure is NtustScoreError.ParseFailed)
        assertNull(cache.loadScoreReport(STUDENT))
    }

    @Test
    fun `a course's grade is the cached report's of its own term, and follows one kept meanwhile`() = runTest {
        fun course(term: String, grade: String) = CourseGrade(term = term, code = "CS1001301", name = "Calculus", grade = grade, status = GradeStatus.GRADED)
        cache.saveScoreReport(report.copy(courses = listOf(course("1132", "E"))), STUDENT, series.current)
        val grades = service.courseGrade({ signedIn }, "CS1001301", "1141").map { it?.grade }
        assertNull("another term's grade is not this one's", grades.first())
        val seen = Channel<String?>(Channel.UNLIMITED)
        val following = launch { grades.collect { seen.send(it) } }
        assertNull(seen.receive())

        answer.complete(report.copy(courses = listOf(course("1132", "E"), course("11401", "A+"))))
        service.fetchScoreReport(STUDENT, "not-a-password", series.current, forceRefresh = true)
        assertEquals("A+", seen.receive())
        following.cancelAndJoin()

        signedIn = null
        assertNull(service.courseGrade({ signedIn }, "CS1001301", "1141").first())
    }

    private companion object {
        const val STUDENT = "TEST00001"
    }
}
