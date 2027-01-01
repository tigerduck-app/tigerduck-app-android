package org.ntust.app.tigerduck.evaluation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.JvmContext

/** The red dot's last check and the unsure courses, as the iPhone's `CourseEvaluationReminderTests` hold them. */
class EvaluationMemoryTest {

    private val context = JvmContext()
    private val series = SignInSeries()
    private val signIn = series.current
    private val memory = EvaluationMemory(context)
    private val start = 1_700_000_000_000L
    private val day = 24 * 60 * 60 * 1000L

    private fun list(vararg done: Boolean, term: EvaluationTerm = EvaluationTerm.FINAL) = EvaluationList(
        term,
        done.mapIndexed { index, isDone ->
            EvaluationCourse(
                "CC99011$index", "", "", EvaluationSection.GENERAL, isDone,
                if (isDone) null else EvaluationCourse.Opening("0", "T00$index"),
            )
        },
        "t",
    )

    @Test
    fun `a list with a course left shows the dot in either term, and an all-done, empty or missing list does not`() {
        assertEquals(EvaluationCheck.Outcome.Pending(2), EvaluationCheck.of(list(true, false, false), start).outcome)
        assertTrue(EvaluationCheck.of(list(false, term = EvaluationTerm.MIDTERM), start).showsDot(start))
        assertEquals(EvaluationCheck.Outcome.AllDone, EvaluationCheck.of(list(true, true), start).outcome)
        assertEquals(EvaluationCheck.Outcome.NoList, EvaluationCheck.of(list(), start).outcome)
        assertEquals(EvaluationCheck.Outcome.NoList, EvaluationCheck.of(null, start).outcome)
        assertFalse(listOf(list(true), list(), null).any { EvaluationCheck.of(it, start).showsDot(start) })
    }

    @Test
    fun `a withdrawn course leaves no dot`() {
        val withdrawn = EvaluationCourse("CC9901199", "", "", EvaluationSection.GENERAL, isDone = false, opening = null)
        val done = EvaluationCourse("CC9901198", "", "", EvaluationSection.GENERAL, isDone = true, opening = null)
        assertEquals(EvaluationCheck.Outcome.AllDone, EvaluationCheck.of(EvaluationList(EvaluationTerm.FINAL, listOf(withdrawn, done), "t"), start).outcome)
    }

    @Test
    fun `every course done holds for 3 days and no list for 1, while courses left and a clock set back read again`() {
        val allDone = EvaluationCheck.of(list(true), start)
        assertTrue(allDone.isFresh(start + 3 * day - 1))
        assertFalse(allDone.isFresh(start + 3 * day))
        assertFalse(allDone.isFresh(start - 60_000))
        val noList = EvaluationCheck.of(null, start)
        assertTrue(noList.isFresh(start + day - 1))
        assertFalse(noList.isFresh(start + day))
        assertFalse(EvaluationCheck.of(list(false), start).isFresh(start))
    }

    @Test
    fun `a pending result shows its dot for 3 days after its read began, and not under a clock set back past it`() {
        val pending = EvaluationCheck.of(list(false), start)
        assertTrue(pending.showsDot(start))
        assertTrue(pending.showsDot(start + 3 * day - 1))
        assertFalse(pending.showsDot(start + 3 * day))
        assertFalse(pending.showsDot(start - 60_000))
    }

    @Test
    fun `a refused password drops a pending result read before it, and nothing else`() {
        val refusedAt = start + 60_000
        memory.record(list(false), start, signIn, nowMs = start)
        memory.forgetPending(refusedAt, signIn)
        assertNull(memory.check.value)
        assertNull(EvaluationMemory(context).check.value)

        // One read since the refusal, on a session still signed in, stands.
        memory.record(list(false), refusedAt, signIn, nowMs = refusedAt)
        memory.forgetPending(refusedAt, signIn)
        assertEquals(EvaluationCheck.Outcome.Pending(1), memory.check.value?.outcome)

        memory.record(list(true), refusedAt + 1, signIn, nowMs = refusedAt + 1)
        memory.forgetPending(refusedAt + 2, signIn)
        assertEquals(EvaluationCheck.Outcome.AllDone, memory.check.value?.outcome)
    }

    @Test
    fun `a read under way as the password is refused brings no dot back, and one after the refusal or the fix counts`() {
        val refusedAt = start + 60_000
        memory.forgetPending(refusedAt, signIn)
        memory.record(list(false), start, signIn, nowMs = refusedAt + 1)
        assertNull(memory.check.value)
        assertNull(EvaluationMemory(context).check.value)

        // Nothing left to fill is no dot, whenever it was read.
        memory.record(list(true), start, signIn, nowMs = refusedAt + 1)
        assertEquals(EvaluationCheck.Outcome.AllDone, memory.check.value?.outcome)
        memory.record(list(false), refusedAt, signIn, nowMs = refusedAt + 1)
        assertEquals(EvaluationCheck.Outcome.Pending(1), memory.check.value?.outcome)

        // The school took a password again: no refusal holds, whatever the clock says since.
        memory.forgetAccount()
        memory.forgetPending(refusedAt, signIn)
        memory.forgetPending(null, signIn)
        memory.record(list(false), start, signIn, nowMs = refusedAt + 1)
        assertEquals(EvaluationCheck.Outcome.Pending(1), memory.check.value?.outcome)
    }

    @Test
    fun `a refusal says nothing of the next account`() {
        memory.forgetPending(start + 60_000, signIn)
        memory.forgetAccount()
        memory.record(list(false), start, signIn, nowMs = start + 60_000)
        assertEquals(EvaluationCheck.Outcome.Pending(1), memory.check.value?.outcome)
    }

    @Test
    fun `a refusal of a sign-in that ended drops nothing`() {
        memory.record(list(false), start, signIn, nowMs = start)
        series.end()
        memory.forgetPending(start + 1, signIn)
        assertEquals(EvaluationCheck.Outcome.Pending(1), memory.check.value?.outcome)
    }

    @Test
    fun `an automatic check waits out a fresh result and 30 minutes after any attempt`() {
        val pending = EvaluationCheck.of(list(false), start)
        val halfHour = EvaluationReminder.ATTEMPT_INTERVAL_MS
        assertTrue(EvaluationReminder.isDue(null, null, start))
        assertFalse(EvaluationReminder.isDue(EvaluationCheck.of(list(true), start), null, start))
        assertFalse(EvaluationReminder.isDue(pending, start, start + halfHour - 1))
        assertFalse(EvaluationReminder.isDue(null, start, start + 60_000))
        assertTrue(EvaluationReminder.isDue(pending, start, start + halfHour))
        assertTrue(EvaluationReminder.isDue(pending, start, start - 60_000))
    }

    /** #1061: a pull every half hour at most, as iOS's, but at once while the dot may be out of date. */
    @Test
    fun `a pull reads past a fresh result, but not twice in 30 minutes unless the red dot shows`() {
        val done = EvaluationCheck.of(list(true), start)
        val halfHour = EvaluationReminder.ATTEMPT_INTERVAL_MS
        assertFalse(EvaluationReminder.isDue(done, start, start + halfHour - 1, manual = true))
        assertTrue(EvaluationReminder.isDue(done, start, start + halfHour, manual = true))
        val open = EvaluationCheck.of(list(false), start)
        assertTrue(open!!.showsDot(start + 1))
        assertTrue(EvaluationReminder.isDue(open, start, start + 1, manual = true))
    }

    @Test
    fun `a read that began before the stored one is dropped, unless the stored one is ahead of the clock`() {
        memory.record(list(true), start, signIn, nowMs = start)
        memory.record(list(false), start - 1, signIn, nowMs = start)
        assertEquals(EvaluationCheck.Outcome.AllDone, memory.check.value?.outcome)
        memory.record(list(false), start + 1, signIn, nowMs = start + 1)
        assertEquals(EvaluationCheck.Outcome.Pending(1), memory.check.value?.outcome)

        memory.record(list(false, false), start + day, signIn, nowMs = start + day)
        memory.record(list(false), start + 2, signIn, nowMs = start + 2)
        assertEquals(EvaluationCheck.Outcome.Pending(1), memory.check.value?.outcome)
        assertEquals(EvaluationCheck.Outcome.Pending(1), EvaluationMemory(context).check.value?.outcome)
    }

    @Test
    fun `a sign-in that ended writes nothing, and the school's sign-out forgets it all`() {
        memory.record(list(false), start, signIn, nowMs = start)
        memory.noteAttempt(start, signIn)
        memory.markUnsure("CC9901101", signIn)
        series.end()
        memory.record(list(true), start + 1, signIn, nowMs = start + 1)
        memory.markUnsure("CS9902202", signIn)
        assertEquals(EvaluationCheck.Outcome.Pending(1), memory.check.value?.outcome)
        assertEquals(setOf("CC9901101"), memory.unsure.value)

        memory.forgetAccount()
        assertNull(memory.check.value)
        assertNull(memory.checkAttemptedAtMs)
        assertTrue(memory.unsure.value.isEmpty())
        assertTrue(context.getSharedPreferences("course_evaluations", 0).all.isEmpty())
    }

    @Test
    fun `an unsure mark counts only once it is on disk, and one the disk refused leaves no trace`() {
        val prefs = RecordingPreferences()
        val memory = EvaluationMemory(prefs)
        prefs.diskFull = true
        assertEquals(EvaluationMemory.Mark.REFUSED, memory.markUnsure("CC9901101", signIn))
        assertTrue(memory.unsure.value.isEmpty())
        // Neither the next start nor the next write of anything else, which writes Android's whole copy, holds it.
        assertTrue(EvaluationMemory(prefs.disk).unsure.value.isEmpty())
        assertTrue(EvaluationMemory(prefs).unsure.value.isEmpty())

        prefs.diskFull = false
        assertEquals(EvaluationMemory.Mark.ON_DISK, memory.markUnsure("CC9901101", signIn))
        assertEquals(setOf("CC9901101"), EvaluationMemory(prefs.disk).unsure.value)
        // A mark on disk already holds, whatever the disk takes now.
        prefs.diskFull = true
        assertEquals(EvaluationMemory.Mark.ON_DISK, memory.markUnsure("CC9901101", signIn))
    }

    @Test
    fun `a sign-in that ended marks nothing, and is no refusal of the disk's`() {
        val prefs = RecordingPreferences()
        val memory = EvaluationMemory(prefs)
        series.end()
        assertEquals(EvaluationMemory.Mark.SIGNED_OUT, memory.markUnsure("CC9901101", signIn))
        prefs.diskFull = true
        assertEquals(EvaluationMemory.Mark.SIGNED_OUT, memory.markUnsure("CC9901101", signIn))
        assertTrue(memory.unsure.value.isEmpty())
        assertTrue(EvaluationMemory(prefs).unsure.value.isEmpty())
    }

    @Test
    fun `a clear that never reaches disk leaves the course held at the next start`() {
        val prefs = RecordingPreferences()
        val memory = EvaluationMemory(prefs)
        assertEquals(EvaluationMemory.Mark.ON_DISK, memory.markUnsure("CC9901101", signIn))
        memory.clearUnsure("CC9901101", signIn)
        assertTrue(memory.unsure.value.isEmpty())
        // The clear is written later (apply); lost, as with storage full, the course stays held: one tap skips it.
        assertEquals(setOf("CC9901101"), EvaluationMemory(prefs.disk).unsure.value)
    }

    @Test
    fun `an unsure course is held until the list shows it done, even while a list leaves it out`() {
        listOf("CC9901101", "CS9902202", "GE9908808").forEach { memory.markUnsure(it, signIn) }
        val shown = EvaluationList(
            EvaluationTerm.FINAL,
            listOf(
                EvaluationCourse("CC9901101", "", "", EvaluationSection.GENERAL, false, EvaluationCourse.Opening("0", "T001")),
                EvaluationCourse("CS9902202", "", "", EvaluationSection.GENERAL, true, null),
            ),
            "t",
        )
        memory.settleUnsure(shown, signIn)
        assertEquals(setOf("CC9901101", "GE9908808"), memory.unsure.value)
        assertEquals(setOf("CC9901101", "GE9908808"), EvaluationMemory(context).unsure.value)
    }
}
