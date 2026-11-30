package org.ntust.app.tigerduck.push

import android.app.Application
import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.push.VersionReport.Outcome
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * [VersionReport]: the first start of a build tells the backend its version until one report lands,
 * and an `app_version_retired` waits for the backend's answer to it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class VersionReportTest {

    private val prefs = RuntimeEnvironment.getApplication()
        .getSharedPreferences("version-report-test", Context.MODE_PRIVATE)

    // Runs each report up to its first suspension at once, so a test reads its effect straight away.
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    private var sent = 0

    // The monotonic clock the report reads, which a test moves.
    private var now = 1_000L

    /** A report of [build] whose sends answer [outcomes] in turn, the last one from then on. */
    private fun report(build: Long, vararg outcomes: Outcome) = VersionReport(prefs, scope, build, { now }) {
        sent++
        outcomes[minOf(sent, outcomes.size) - 1]
    }

    /** [VersionReport.holdsRetirement] for a request sent now. */
    private fun VersionReport.holdsRetirement() = holdsRetirement(sentAt = now)

    @Test
    fun `the first start of a build sends its version, and later starts do not`() {
        report(31, Outcome.LANDED).reportIfDue()
        assertEquals(1, sent)

        report(31, Outcome.LANDED).reportIfDue()
        assertEquals("the backend has this build already", 1, sent)
    }

    @Test
    fun `an update sends the new build's version`() {
        report(31, Outcome.LANDED).reportIfDue()

        report(32, Outcome.LANDED).reportIfDue()

        assertEquals(2, sent)
    }

    @Test
    fun `a report that did not land is sent again at the next start`() {
        report(31, Outcome.UNREACHED).reportIfDue()
        report(31, Outcome.REFUSED).reportIfDue()
        report(31, Outcome.UNSENT).reportIfDue()

        report(31, Outcome.LANDED).reportIfDue()

        assertEquals(4, sent)
    }

    @Test
    fun `a registration that landed with this build's version stands for the report`() {
        report(31).recordLanded()

        report(31, Outcome.LANDED).reportIfDue()

        assertEquals(0, sent)
    }

    @Test
    fun `a retirement waits while the report is out, and asks for no second one`() {
        val answer = CompletableDeferred<Outcome>()
        val report = VersionReport(prefs, scope, 31, { now }) { sent++; answer.await() }
        report.reportIfDue()

        assertTrue("the backend may be judging the build that ran before", report.holdsRetirement())
        assertTrue(report.holdsRetirement())
        assertEquals("one report on the wire at a time", 1, sent)

        answer.complete(Outcome.LANDED)

        assertFalse("the backend has this build's version, so it judged this build", report.holdsRetirement())
    }

    @Test
    fun `a retirement after a report the backend refused is about this build`() {
        val report = report(31, Outcome.REFUSED)
        report.reportIfDue()

        assertFalse(report.holdsRetirement())
        assertEquals(1, sent)
    }

    @Test
    fun `a retirement with no report to send is about this build`() {
        // Signed out, before consent, the demo: no account row holds an older version to correct.
        val report = report(31, Outcome.UNSENT)
        report.reportIfDue()

        assertFalse(report.holdsRetirement())
    }

    @Test
    fun `a retirement after a report that did not reach the backend sends it again and waits`() {
        val report = report(31, Outcome.UNREACHED, Outcome.LANDED)
        report.reportIfDue()

        assertTrue(report.holdsRetirement())
        assertEquals("the retirement says the backend can be reached now", 2, sent)
        assertFalse(report.holdsRetirement())
    }

    @Test
    fun `a retirement of a build the backend has is never held`() {
        report(31).recordLanded()

        assertFalse(report(31, Outcome.LANDED).holdsRetirement())
        assertEquals(0, sent)
    }

    @Test
    fun `a retirement of a request sent before the report landed is held, and one sent after is not`() {
        val answer = CompletableDeferred<Outcome>()
        val report = VersionReport(prefs, scope, 31, { now }) { sent++; answer.await() }
        report.reportIfDue()
        val sentWhileOut = now + 10
        now += 50
        answer.complete(Outcome.LANDED)

        assertTrue("the backend judged it by the build before", report.holdsRetirement(sentAt = sentWhileOut))
        assertFalse("it judged this one by this build", report.holdsRetirement(sentAt = now + 1))
        assertEquals("a late answer asks for no report", 1, sent)
    }

    @Test
    fun `a retirement of a request sent before a token registration landed is held`() {
        val report = report(31, Outcome.LANDED)
        val sentBefore = now
        now += 50
        report.recordLanded()

        assertTrue(report.holdsRetirement(sentAt = sentBefore))
        assertFalse(report.holdsRetirement(sentAt = now + 1))
        assertEquals(0, sent)
    }

    @Test
    fun `a build reported in an earlier process sets no cutoff, whatever registers later`() {
        report(31).recordLanded()
        val report = report(31, Outcome.LANDED)
        val sentBefore = now
        now += 50

        report.recordLanded()

        assertFalse("the backend has had this build since before", report.holdsRetirement(sentAt = sentBefore))
    }

    @Test
    fun `later registrations keep the first landing time`() {
        val report = report(31, Outcome.LANDED)
        report.recordLanded()
        val sentAfterFirst = now + 10
        now += 50

        report.recordLanded()

        assertFalse("judged by this build, which had landed", report.holdsRetirement(sentAt = sentAfterFirst))
    }
}
