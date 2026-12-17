package org.ntust.app.tigerduck.auth

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.ntust.app.tigerduck.network.MoodleWebserviceError
import org.ntust.app.tigerduck.network.SsoFixtures
import org.ntust.app.tigerduck.shared.StoredPasswordSchedule
import org.ntust.app.tigerduck.util.JvmContext

/**
 * The waits between automatic posts of a stored password the school refused, in place of the latch
 * that held them off until the user signed in by hand (tigerduck-app/tigerduck-app#768): 10
 * seconds, 1 minute and 5 minutes after the first three refusals in a row, then 6 hours each time.
 */
class StoredPasswordScheduleTest {

    private lateinit var prefs: SharedPreferences
    private var stored: Pair<String, String>? = STUDENT to PASSWORD
    private var clock = 1_800_000_000_000L

    @Before
    fun setUp() {
        prefs = JvmContext().getSharedPreferences("schedule-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
    }

    private fun latch() = PersistedStoredPasswordLatch(prefs, now = { clock }) { stored }

    private fun PersistedStoredPasswordLatch.refuse() = markRejected(generation, STUDENT, PASSWORD, "Wrong password")

    private fun PersistedStoredPasswordLatch.fail(failure: PostFailure) = markFailed(generation, STUDENT, PASSWORD, failure)

    @Test
    fun `the waits are 10 seconds, 1 minute, 5 minutes, then 6 hours each time`() {
        assertEquals(
            listOf(10_000L, 60_000L, 300_000L, 21_600_000L, 21_600_000L),
            (1..5).map(StoredPasswordSchedule::delayMs),
        )
    }

    @Test
    fun `each refusal holds the next automatic post back for its wait, from the refusal`() {
        val latch = latch()
        assertFalse(latch.postMustWait())

        listOf(10_000L, 60_000L, 300_000L, 21_600_000L, 21_600_000L).forEach { wait ->
            latch.refuse()
            assertEquals(clock + wait, latch.retryAt())
            clock += wait - 1
            assertTrue(latch.postMustWait())
            clock += 1
            assertFalse(latch.postMustWait())
        }
        assertEquals(5, latch.refusals.value)
    }

    @Test
    fun `a clock set back before the refusal lets the post go`() {
        val latch = latch()
        latch.refuse()

        clock -= 60_000

        assertFalse(latch.postMustWait())
        assertEquals(clock, latch.retryAt())
    }

    @Test
    fun `the count and its wait last into the next process`() {
        latch().apply { refuse(); refuse() }

        val restarted = latch()

        assertEquals(2, restarted.refusals.value)
        assertEquals(clock + 60_000, restarted.retryAt())
        assertTrue(restarted.isRejected)
    }

    @Test
    fun `a post the school takes ends the count and the notice, in this process and the next`() {
        val latch = latch()
        latch.refuse()
        latch.refuse()

        latch.markAccepted(latch.generation, STUDENT, PASSWORD)

        assertEquals(0, latch.refusals.value)
        assertNull(latch.retryAt())
        assertNull(latch.rejection.value)
        assertEquals(0, latch().refusals.value)
        assertFalse(latch().isRejected)
        // The next refusal starts the quick ones again.
        latch.refuse()
        assertEquals(clock + 10_000, latch.retryAt())
    }

    @Test
    fun `an accepted post of a password no longer stored, or after a clear, ends nothing`() {
        val latch = latch()
        val before = latch.generation
        latch.refuse()
        stored = STUDENT to "new-password"
        latch.markAccepted(latch.generation, STUDENT, PASSWORD)
        assertEquals(1, latch.refusals.value)

        stored = STUDENT to PASSWORD
        latch.markAccepted(before - 1, STUDENT, PASSWORD)
        assertEquals(1, latch.refusals.value)
    }

    @Test
    fun `a sign-in by hand or a sign-out ends the count`() {
        val latch = latch()
        latch.refuse()
        latch.refuse()

        latch.clear()

        assertEquals(0, latch.refusals.value)
        assertFalse(latch.postMustWait())
        assertEquals(0, latch().refusals.value)
    }

    @Test
    fun `with no account stored nothing waits`() {
        val latch = latch()
        latch.refuse()

        stored = null

        assertFalse(latch.postMustWait())
        assertNull(latch.retryAt())
    }

    @Test
    fun `later refusals keep the notice of the first, so a banner closed for it stays closed`() {
        val latch = latch()
        latch.markRejected(latch.generation, STUDENT, PASSWORD, "Wrong account or password")
        val first = latch.rejection.value
        clock += 10_000

        latch.markRejected(latch.generation, STUDENT, PASSWORD, "Locked")

        assertSame(first, latch.rejection.value)
        assertEquals(2, latch.refusals.value)
    }

    @Test
    fun `a device the old latch held tries once at once, then every 6 hours`() {
        // What the latch wrote before the retries.
        prefs.edit().putBoolean("stored_password_rejected", true)
            .putString("stored_password_rejected_reason", WRONG_PASSWORD_LINE).commit()

        val latch = latch()

        assertFalse(latch.postMustWait())
        assertTrue(latch.isRejected)
        assertEquals(WRONG_PASSWORD_LINE, latch.rejection.value?.reason)
        latch.refuse()
        assertEquals(clock + 21_600_000, latch.retryAt())
        assertFalse(prefs.contains("stored_password_rejected"))
    }

    @Test
    fun `the waits after a post whose answer never came stop growing at 5 minutes`() {
        assertEquals(
            listOf(10_000L, 60_000L, 300_000L, 300_000L, 300_000L),
            (1..5).map { StoredPasswordSchedule.delayMs(it, answered = false) },
        )
    }

    @Test
    fun `a post whose answer never came waits 10 seconds, 1 minute, 5 minutes, then every 5 minutes, quietly`() {
        val latch = latch()

        listOf(10_000L, 60_000L, 300_000L, 300_000L, 300_000L, 300_000L).forEach { wait ->
            latch.fail(PostFailure.NoAnswer())
            assertEquals(clock + wait, latch.retryAt())
            clock += wait
        }
        assertEquals(6, latch.refusals.value)
        assertNull(latch.rejection.value)
        assertFalse(latch.isRejected)
    }

    @Test
    fun `a sign-in page with no known message waits as a refusal does, 6 hours from the fourth, quietly`() {
        val latch = latch()

        listOf(10_000L, 60_000L, 300_000L, 21_600_000L, 21_600_000L).forEach { wait ->
            latch.fail(PostFailure.NotAccepted)
            assertEquals(clock + wait, latch.retryAt())
            clock += wait
        }
        assertNull(latch.rejection.value)
        assertFalse(latch.isRejected)
    }

    @Test
    fun `a wrong password after quiet failures brings the notice, and quiet ones after it keep it`() {
        val latch = latch()
        latch.fail(PostFailure.NotAccepted)
        latch.fail(PostFailure.NoAnswer())
        assertNull(latch.rejection.value)

        latch.markRejected(latch.generation, STUDENT, PASSWORD, WRONG_PASSWORD_LINE)
        val notice = latch.rejection.value
        assertEquals(WRONG_PASSWORD_LINE, notice?.reason)

        latch.fail(PostFailure.NotAccepted)
        latch.fail(PostFailure.NoAnswer())
        assertSame(notice, latch.rejection.value)
        assertTrue(latch().isRejected)
        assertEquals(5, latch.refusals.value)
        // The last answer was lost, so the wait stops at 5 minutes, even this far down.
        assertEquals(clock + 300_000, latch.retryAt())
    }

    @Test
    fun `which failure came last, and whether the password was called wrong, last into the next process`() {
        latch().apply { repeat(4) { fail(PostFailure.NoAnswer()) } }
        assertEquals(clock + 300_000, latch().retryAt())
        assertFalse(latch().isRejected)

        latch().fail(PostFailure.NotAccepted)
        assertEquals(clock + 21_600_000, latch().retryAt())
        assertFalse(latch().isRejected)
    }

    /** A 429 to the password: never sooner than the school asked, and never past the 6 hours. */
    @Test
    fun `a lost answer that asked to wait longer waits that long, up to 6 hours, in the next process too`() {
        assertEquals(1_000_000L + 900_000L, StoredPasswordSchedule.retryAt(1, 1_000_000L, 1_000_000L, answered = false, askedMs = 900_000L))
        assertEquals(1_000_000L + 10_000L, StoredPasswordSchedule.retryAt(1, 1_000_000L, 1_000_000L, answered = false, askedMs = 2_000L))

        val latch = latch()
        latch.fail(PostFailure.NoAnswer(retryAfterMs = 2 * 60 * 60_000L))
        assertEquals(clock + 2 * 60 * 60_000L, latch.retryAt())
        assertEquals(clock + 2 * 60 * 60_000L, latch().retryAt())

        latch.fail(PostFailure.NoAnswer(retryAfterMs = 10 * 24 * 60 * 60_000L))
        assertEquals(clock + 21_600_000L, latch.retryAt())

        // The next failure that asks nothing waits by the schedule alone.
        latch.fail(PostFailure.NoAnswer())
        assertEquals(clock + 300_000L, latch.retryAt())
    }

    @Test
    fun `a count an older build kept shows the notice only for the school's wrong-password line`() {
        fun olderBuild(reason: String?) {
            prefs.edit().clear().putInt("stored_password_refusals", 2).putLong("stored_password_refused_at", clock)
                .apply { if (reason != null) putString("stored_password_rejected_reason", reason) }.commit()
        }

        olderBuild(WRONG_PASSWORD_LINE)
        assertTrue(latch().isRejected)
        assertEquals(WRONG_PASSWORD_LINE, latch().rejection.value?.reason)

        olderBuild("請先完成驗證碼")
        assertFalse(latch().isRejected)
        assertEquals(clock + 60_000, latch().retryAt())

        olderBuild(null)
        assertFalse(latch().isRejected)
        assertTrue(latch().postMustWait())
    }

    @Test
    fun `an automatic harvest waits out the refusal, then posts`() = runTest {
        val latch = latch()
        latch.refuse()
        var posted = 0
        suspend fun harvest() = runCatching {
            latch.guardAutomaticHarvest(STUDENT, PASSWORD) { posting -> posting.post { posted++ } }
        }

        assertTrue(harvest().exceptionOrNull() is MoodleWebserviceError.SsoLoginRejected)
        assertEquals(0, posted)

        clock += 10_000
        assertTrue(harvest().isSuccess)
        assertEquals(1, posted)
        assertEquals(0, latch.refusals.value)
        assertNull(latch.rejection.value)
    }

    @Test
    fun `a harvest that got its token without a post leaves the count`() = runTest {
        val latch = latch()
        latch.refuse()
        clock += 10_000

        latch.guardAutomaticHarvest(STUDENT, PASSWORD) { _ -> "token" }

        assertEquals(1, latch.refusals.value)
        assertTrue(latch.isRejected)
    }

    private companion object {
        const val STUDENT = "B00000000"
        const val PASSWORD = "old-password"
        const val WRONG_PASSWORD_LINE = SsoFixtures.WRONG_PASSWORD_LINE
    }
}
