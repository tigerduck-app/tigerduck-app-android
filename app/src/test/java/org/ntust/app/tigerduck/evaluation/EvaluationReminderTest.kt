package org.ntust.app.tigerduck.evaluation

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.JvmContext

/** The automatic check of the list for the red dot, as the iPhone's `CourseEvaluationReminderTests` hold it. */
class EvaluationReminderTest {

    private val series = SignInSeries()
    private val memory = EvaluationMemory(JvmContext())
    private val claims = EvaluationClaims()
    private var reads = 0
    private var may = true
    private var demo = false
    private var online = true
    private var now = 1_700_000_000_000L
    private var gate: CompletableDeferred<Unit>? = null
    private var reading = 0
    private var mostAtOnce = 0

    private val site = object : EvaluationSite {
        override val signIn: SignIn get() = series.current
        override val studentId = "B11015000"
        override val english = false
        override suspend fun openList(): EvaluationList {
            reads++
            reading++
            mostAtOnce = maxOf(mostAtOnce, reading)
            try {
                gate?.await()
            } finally {
                reading--
            }
            return EvaluationFixtures.list()
        }
        override suspend fun list(term: EvaluationTerm) = error("not here")
        override suspend fun form(course: EvaluationCourse, list: EvaluationList): EvaluationForm {
            reads++
            return EvaluationFixtures.form("CourseEvaluationFormA")
        }
        override suspend fun forms(courses: List<EvaluationCourse>, list: EvaluationList) = error("not here")
        override suspend fun captcha() = error("not here")
        override suspend fun submit(body: String, form: EvaluationForm, before: EvaluationList) = error("never posted here")
    }

    private fun TestScope.reminder() = EvaluationReminder(
        memory, claims, credentials = { "B11015000" to "not-a-password" }, sites = { _, _, _ -> site },
        mayStart = { may }, inDemo = { demo }, online = { online }, scope = this, now = { now },
    )

    @Test
    fun `no check while the page is open, a post is under way, the demo, or what else holds it back`() = runTest {
        val reminder = reminder()
        assertTrue(reminder.mayCheck())
        reminder.screenAppeared()
        reminder.screenAppeared()
        reminder.screenDisappeared()
        assertFalse(reminder.mayCheck())
        reminder.screenDisappeared()
        reminder.screenDisappeared()
        assertEquals(0, reminder.screensOpen)
        assertTrue(reminder.mayCheck())

        val claimed = claims.claim(listOf("CC9901100"))
        assertFalse(reminder.mayCheck())
        claims.release(claimed)

        may = false
        assertFalse(reminder.mayCheck())
        may = true
        demo = true
        assertFalse(reminder.mayCheck())
        demo = false
        assertTrue(reminder.mayCheck())
    }

    @Test
    fun `a due check reads the list once and keeps its result, and one not due reads nothing`() = runTest {
        val reminder = reminder()
        reminder.check(series.current, manual = false)
        advanceUntilIdle()
        assertEquals(1, reads)
        assertEquals(EvaluationCheck.Outcome.Pending(9), memory.check.value?.outcome)
        assertEquals(now, memory.checkAttemptedAtMs)

        reminder.check(series.current, manual = false)
        advanceUntilIdle()
        assertEquals(1, reads)
        reminder.check(series.current, manual = true)
        advanceUntilIdle()
        assertEquals(2, reads)
    }

    @Test
    fun `while the page reads the list no check starts, and a check claimed first is waited for`() = runTest {
        val reminder = reminder()
        gate = CompletableDeferred()
        val page = async { reminder.openList(site) }
        runCurrent()
        reminder.check(series.current, manual = true)
        runCurrent()
        assertEquals(1, reads)
        gate!!.complete(Unit)
        page.await()

        gate = CompletableDeferred()
        reminder.check(series.current, manual = true)
        reminder.check(series.current, manual = true)
        val again = async { reminder.openList(site) }
        runCurrent()
        assertEquals(2, reads)
        gate!!.complete(Unit)
        again.await()
        assertEquals(3, reads)
        assertEquals(1, mostAtOnce)
    }

    @Test
    fun `a post waits for the page's reads under way, and a read or check asked for meanwhile waits for the post`() = runTest {
        val reminder = reminder()
        val events = mutableListOf<String>()
        gate = CompletableDeferred()
        val refresh = async { reminder.openList(site).also { events += "read ended" } }
        runCurrent()
        val inside = CompletableDeferred<Unit>()
        val post = async {
            reminder.posting {
                events += "post began"
                inside.await()
                events += "post ended"
            }
        }
        runCurrent()
        assertEquals(emptyList<String>(), events)
        gate!!.complete(Unit)
        runCurrent()
        assertEquals(listOf("read ended", "post began"), events)

        val again = async { reminder.openList(site).also { events += "read again" } }
        val form = async { reminder.form(EvaluationFixtures.course(), EvaluationFixtures.list(), site).also { events += "form read" } }
        runCurrent()
        assertEquals(1, reads)
        assertFalse(reminder.mayCheck())
        inside.complete(Unit)
        post.await()
        again.await()
        form.await()
        refresh.await()
        assertEquals(3, reads)
        assertEquals(listOf("read ended", "post began", "post ended"), events.take(3))
        assertEquals(setOf("read again", "form read"), events.drop(3).toSet())
        assertTrue(reminder.mayCheck())
    }

    @Test
    fun `nothing is read offline, signed out, or in the demo, and the demo records nothing`() = runTest {
        val reminder = reminder()
        online = false
        reminder.check(series.current, manual = true)
        online = true
        demo = true
        reminder.check(series.current, manual = true)
        reminder.record(EvaluationFixtures.list(), now, series.current)
        demo = false
        val ended = series.current
        series.end()
        reminder.check(ended, manual = true)
        advanceUntilIdle()
        assertEquals(0, reads)
        assertNull(memory.check.value)
    }
}
