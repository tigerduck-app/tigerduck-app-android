package org.ntust.app.tigerduck.evaluation

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.network.backend.BackendError
import org.ntust.app.tigerduck.network.backend.BackendException
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInSeries
import java.io.IOException
import kotlin.coroutines.ContinuationInterceptor

/** The send ledger: a page goes once it is answered, and again on a later visit after a failure. */
class EvaluationReportsTest {

    private class Backend : EvaluationBackend {
        val sent = mutableListOf<EvaluationReport>()
        val sentOn = mutableListOf<ContinuationInterceptor?>()
        var answer: suspend () -> Unit = {}

        override suspend fun readCaptcha(png: ByteArray, signIn: SignIn): String? = error("not here")
        override suspend fun rules(base: String, etag: String?): RulesAnswer = error("not here")
        override suspend fun report(report: EvaluationReport, signIn: SignIn) {
            sent += report
            sentOn += currentCoroutineContext()[ContinuationInterceptor]
            answer()
        }
    }

    private val backend = Backend()
    private val prefs = RecordingPreferences()
    private val page = EvaluationFixtures.page("CourseEvaluationFormA")

    private fun TestScope.reports(work: CoroutineDispatcher = StandardTestDispatcher(testScheduler)) =
        EvaluationReports(backend, prefs, this, appVersion = "4.2.0", work = work)

    private fun EvaluationReports.form(signIn: SignIn = SignInSeries().current, studentId: String = "B11015000", page: String = this@EvaluationReportsTest.page) =
        send(EvaluationReport.Kind.UNKNOWN_FORM, EvaluationTerm.FINAL, listOf("notice x B11015000"), page, studentId, "\"v1\"", signIn)

    private fun refusal(status: Int): suspend () -> Unit = { throw BackendException(BackendError(status, null), "HTTP $status") }

    @Test
    fun `a page goes redacted, once it is answered`() = runTest {
        val reports = reports()
        reports.form()
        advanceUntilIdle()
        reports.form()
        advanceUntilIdle()
        assertEquals(1, backend.sent.size)
        val report = backend.sent.single()
        assertFalse("B11015000" in report.page || "REDACTED-1" in report.page)
        assertEquals(listOf("notice x STUDENT_ID"), report.problems)
        assertEquals("android", report.platform)
        assertEquals("\"v1\"", report.rulesEtag)
        assertEquals(1, reports.reported().size)
    }

    @Test
    fun `a failed send goes again on a later visit, and a page dropped for good does not`() = runTest {
        val reports = reports()
        backend.answer = { throw IOException("offline") }
        reports.form()
        advanceUntilIdle()
        backend.answer = refusal(503)
        reports.form()
        advanceUntilIdle()
        backend.answer = refusal(413)
        reports.form()
        advanceUntilIdle()
        reports.form()
        advanceUntilIdle()
        assertEquals(3, backend.sent.size)
        assertEquals(1, reports.reported().size)
        backend.answer = refusal(422)
        reports.form(page = EvaluationFixtures.page("CourseEvaluationFormB"))
        reports.form(page = EvaluationFixtures.page("CourseEvaluationFormB"))
        advanceUntilIdle()
        assertEquals(4, backend.sent.size)
    }

    @Test
    fun `a 429 holds the student's reports until the next launch`() = runTest {
        val reports = reports()
        backend.answer = refusal(429)
        reports.form()
        advanceUntilIdle()
        backend.answer = {}
        assertNull(reports.form(page = EvaluationFixtures.page("CourseEvaluationFormB")))
        assertTrue(reports.reported().isEmpty())
        reports.form(studentId = "B11015001", page = EvaluationFixtures.page("CourseEvaluationFormB"))
        advanceUntilIdle()
        val nextLaunch = reports()
        nextLaunch.form()
        advanceUntilIdle()
        assertEquals(3, backend.sent.size)
        assertEquals(2, nextLaunch.reported().size)
    }

    @Test
    fun `the same page asked twice at once goes once`() = runTest {
        val gate = CompletableDeferred<Unit>()
        backend.answer = { gate.await() }
        val reports = reports()
        reports.form()
        reports.form()
        advanceUntilIdle()
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, backend.sent.size)
    }

    @Test
    fun `no page goes without the menu's name, over the backend's length, or under a sign-in that ended`() = runTest {
        val reports = reports()
        reports.form(page = page.replace("class=\"nav-link\">學生", "class=\"nav-link\">"))
        reports.form(page = page.replace("</body>", "x".repeat(EvaluationReports.MAX_PAGE_LENGTH) + "</body>"))
        val series = SignInSeries()
        val ended = series.current
        series.end()
        assertNull(reports.form(signIn = ended))
        advanceUntilIdle()
        assertTrue(backend.sent.isEmpty())
    }

    @Test
    fun `the page is read, redacted and digested on the work dispatcher, never on the caller's thread`() = runTest {
        val work = StandardTestDispatcher(testScheduler, name = "work")
        val reports = reports(work)
        val readsBefore = prefs.reads
        reports.form()
        assertEquals("nothing read before send returns", readsBefore, prefs.reads)
        assertTrue(backend.sent.isEmpty())
        advanceUntilIdle()
        assertEquals(listOf<ContinuationInterceptor?>(work), backend.sentOn)
    }

    @Test
    fun `each sent page is remembered once and only the latest are kept`() {
        val pages = (0 until 200).map(Int::toString)
        assertEquals("5", EvaluationReports.remembering("5", pages).last())
        assertEquals(200, EvaluationReports.remembering("5", pages).size)
        assertEquals(pages.drop(1) + "new", EvaluationReports.remembering("new", pages))
    }
}
