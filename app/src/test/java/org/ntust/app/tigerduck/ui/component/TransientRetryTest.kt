@file:OptIn(ExperimentalCoroutinesApi::class)

package org.ntust.app.tigerduck.ui.component

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.ntust.app.tigerduck.auth.InMemoryStoredPasswordLatch
import org.ntust.app.tigerduck.auth.PasswordAttempt
import org.ntust.app.tigerduck.auth.PasswordSentFailure
import org.ntust.app.tigerduck.auth.postAutomatically
import org.ntust.app.tigerduck.network.MoodleWebserviceError
import org.ntust.app.tigerduck.network.NtustScoreError
import org.ntust.app.tigerduck.network.SsoLoginError
import org.ntust.app.tigerduck.network.backend.BackendError
import org.ntust.app.tigerduck.network.backend.BackendException
import java.net.ConnectException
import java.net.SocketTimeoutException

/**
 * A request that fails for a moment is asked again after 1 s, 3 s and 5 s before its source
 * turns red (#882), counting as loading the whole time; a pull ends the wait at once.
 */
class TransientRetryTest {

    @After
    fun tearDown() = ServerStatusTracker.reset()

    /** A request that fails transiently [failures] times, then answers; each attempt's virtual time. */
    private class Flaky(private val failures: Int, private val error: (attempt: Int) -> Exception = { SocketTimeoutException("timeout") }) {
        val attemptsAt = mutableListOf<Long>()
        fun attempt(now: Long): String {
            attemptsAt += now
            if (attemptsAt.size <= failures) throw error(attemptsAt.size)
            return "answer"
        }
    }

    @Test
    fun `a transient failure is asked again after 1 s, then 3 s, then 5 s`() = runTest {
        val flaky = Flaky(failures = 3)

        val answer = retryingTransient { flaky.attempt(currentTime) }

        assertEquals("answer", answer)
        assertEquals(listOf(0L, 1_000L, 4_000L, 9_000L), flaky.attemptsAt)
    }

    @Test
    fun `an answer on a retry ends the schedule there`() = runTest {
        val flaky = Flaky(failures = 1)

        assertEquals("answer", retryingTransient { flaky.attempt(currentTime) })

        assertEquals(listOf(0L, 1_000L), flaky.attemptsAt)
    }

    @Test
    fun `the last attempt's failure is what the caller gets, only after every retry`() = runTest {
        val flaky = Flaky(failures = Int.MAX_VALUE) { ConnectException("unreachable") }

        try {
            retryingTransient { flaky.attempt(currentTime) }
            fail("the last failure should reach the caller")
        } catch (e: ConnectException) {
            assertEquals("unreachable", e.message)
        }

        assertEquals(listOf(0L, 1_000L, 4_000L, 9_000L), flaky.attemptsAt)
        assertEquals(9_000L, currentTime)
    }

    @Test
    fun `a failure that is the server's or the account's answer is not asked again`() = runTest {
        val finals = listOf(
            MoodleWebserviceError.InvalidCredentials(),
            MoodleWebserviceError.InvalidToken(),
            MoodleWebserviceError.SiteMaintenance(),
            MoodleWebserviceError.HttpStatus(401),
            SsoLoginError.LoginFailed("wrong password"),
            SsoLoginError.InteractiveLoginRequired(),
            BackendException(BackendError(403, null), "refused"),
        )
        for (error in finals) {
            val flaky = Flaky(failures = Int.MAX_VALUE) { error }
            try {
                retryingTransient(ServerKind.MOODLE) { flaky.attempt(currentTime) }
                fail("$error should reach the caller")
            } catch (e: Exception) {
                // The same failure; in a debug run the coroutines library may hand on a copy that wraps it.
                assertTrue("$e", e === error || e.cause === error)
            }
            assertEquals("$error was asked again", 1, flaky.attemptsAt.size)
            assertNull("$error left Moodle loading", ServerStatusTracker.retrying.value[ServerKind.MOODLE])
        }
        assertEquals(0L, currentTime)
    }

    @Test
    fun `a cancellation is passed on at once, never retried`() = runTest {
        var attempts = 0
        try {
            retryingTransient<Unit> { attempts++; throw CancellationException("left the page") }
            fail("the cancellation should reach the caller")
        } catch (_: CancellationException) {
        }
        assertEquals(1, attempts)
    }

    @Test
    fun `the source counts as retrying from the first failure until the last attempt ends`() = runTest {
        val flaky = Flaky(failures = 2)
        val request = async { retryingTransient(ServerKind.MOODLE) { flaky.attempt(currentTime) } }

        runCurrent()
        assertEquals(1, ServerStatusTracker.retrying.value[ServerKind.MOODLE])
        assertEquals("no status is recorded while it retries", ServerStatus.UNKNOWN, ServerStatusTracker.status(ServerKind.MOODLE))

        advanceTimeBy(1_001)
        assertEquals(1, ServerStatusTracker.retrying.value[ServerKind.MOODLE])

        assertEquals("answer", request.await())
        assertNull(ServerStatusTracker.retrying.value[ServerKind.MOODLE])
    }

    @Test
    fun `two requests of one source keep it retrying until both are done`() = runTest {
        val first = Flaky(failures = 1)
        val second = Flaky(failures = 2)
        val a = async { retryingTransient(ServerKind.SCORE_SYSTEM) { first.attempt(currentTime) } }
        val b = async { retryingTransient(ServerKind.SCORE_SYSTEM) { second.attempt(currentTime) } }

        runCurrent()
        assertEquals(2, ServerStatusTracker.retrying.value[ServerKind.SCORE_SYSTEM])
        a.await()
        assertEquals(1, ServerStatusTracker.retrying.value[ServerKind.SCORE_SYSTEM])
        b.await()
        assertNull(ServerStatusTracker.retrying.value[ServerKind.SCORE_SYSTEM])
    }

    @Test
    fun `a pull during a wait ends it, and the retry runs at once`() = runTest {
        val flaky = Flaky(failures = 2)
        val request = async { retryingTransient { flaky.attempt(currentTime) } }

        advanceTimeBy(1_500) // The first retry has failed; the 3 s wait has begun.
        assertEquals(listOf(0L, 1_000L), flaky.attemptsAt)

        RetryWaits.hurry()
        runCurrent()

        assertEquals(listOf(0L, 1_000L, 1_500L), flaky.attemptsAt)
        assertEquals("answer", request.await())
        assertEquals("one request out at a time", 3, flaky.attemptsAt.size)
    }

    @Test
    fun `a pull with nothing waiting changes nothing for the next wait`() = runTest {
        RetryWaits.hurry()
        val flaky = Flaky(failures = 1)

        retryingTransient { flaky.attempt(currentTime) }

        assertEquals(listOf(0L, 1_000L), flaky.attemptsAt)
    }

    @Test
    fun `or null hears the last failure once, after every retry, and gives null`() = runTest {
        val flaky = Flaky(failures = Int.MAX_VALUE)
        val heard = mutableListOf<Pair<Long, Exception>>()

        val answer = retryingOrNull(ServerKind.MOODLE, failed = { heard += currentTime to it }) { flaky.attempt(currentTime) }

        assertNull(answer)
        assertEquals(listOf(9_000L), heard.map { it.first })
        assertTrue(heard.single().second is SocketTimeoutException)
    }

    @Test
    fun `or null gives the answer, and hears nothing, once a retry lands`() = runTest {
        val flaky = Flaky(failures = 1)
        var heard = 0

        assertEquals("answer", retryingOrNull(ServerKind.MOODLE, failed = { heard++ }) { flaky.attempt(currentTime) })
        assertEquals(0, heard)
    }

    @Test
    fun `or null passes a cancellation on, and hears nothing of it`() = runTest {
        var heard = 0
        try {
            retryingOrNull<String>(ServerKind.MOODLE, failed = { heard++ }) { throw CancellationException("signed out") }
            fail("the cancellation should reach the caller")
        } catch (_: CancellationException) {
        }
        assertEquals(0, heard)
    }

    // --- the stored password (#882): a sign-in that sent it ends the retries ----------------

    /** OkHttp's own when a call is cancelled under the request: no failure, nothing recorded (#928). */
    @Test
    fun `or null hears nothing of a call cancelled underneath, and asks it no more`() = runTest {
        var heard = 0
        var attempts = 0

        val answer = retryingOrNull<String>(ServerKind.MOODLE, failed = { heard++ }) {
            attempts++
            throw java.io.IOException("Canceled")
        }

        assertNull(answer)
        assertEquals(0, heard)
        assertEquals(1, attempts)
    }

    /** The server said when to come back: never sooner (#928). */
    @Test
    fun `a 429 is asked again no sooner than its Retry-After`() = runTest {
        val flaky = Flaky(failures = 1) { MoodleWebserviceError.HttpStatus(429, retryAfterMs = 4_000L) }

        assertEquals("answer", retryingTransient { flaky.attempt(currentTime) })

        assertEquals(listOf(0L, 4_000L), flaky.attemptsAt)
    }

    /** A pull ends the app's own wait, never the server's: the request goes no sooner than it asked. */
    @Test
    fun `a pull during a Retry-After wait does not send early`() = runTest {
        val flaky = Flaky(failures = 1) { MoodleWebserviceError.HttpStatus(429, retryAfterMs = 4_000L) }
        val request = async { retryingTransient { flaky.attempt(currentTime) } }

        advanceTimeBy(1_500)
        RetryWaits.hurry()
        runCurrent()
        assertEquals("still inside the server's wait", listOf(0L), flaky.attemptsAt)

        assertEquals("answer", request.await())
        assertEquals(listOf(0L, 4_000L), flaky.attemptsAt)
    }

    @Test
    fun `a pull past a short Retry-After ends the rest of the app's own wait`() = runTest {
        // The schedule's second wait is 3 s; the server asks 2 s of it.
        val flaky = Flaky(failures = 2) { if (it == 2) MoodleWebserviceError.HttpStatus(429, retryAfterMs = 2_000L) else SocketTimeoutException("timeout") }
        val request = async { retryingTransient { flaky.attempt(currentTime) } }

        advanceTimeBy(1_000 + 2_500)
        RetryWaits.hurry()
        runCurrent()

        assertEquals("answer", request.await())
        assertEquals(listOf(0L, 1_000L, 3_500L), flaky.attemptsAt)
    }

    @Test
    fun `a score page's or the sync's 429 that asks for a minute ends the retries`() = runTest {
        listOf(
            NtustScoreError.InvalidResponse(429, retryAfterMs = 60_000L),
            org.ntust.app.tigerduck.push.PushApiException("sync/full failed: HTTP 429", 429, retryAfterMs = 60_000L),
        ).forEach { tooMany ->
            val flaky = Flaky(failures = Int.MAX_VALUE) { tooMany }
            val start = currentTime

            val failure = runCatching { retryingTransient { flaky.attempt(currentTime - start) } }.exceptionOrNull()

            assertTrue("got $failure", failure === tooMany)
            assertEquals(listOf(0L), flaky.attemptsAt)
        }
    }

    @Test
    fun `a 429 that asks for longer than the retries wait ends them at once`() = runTest {
        val flaky = Flaky(failures = Int.MAX_VALUE) {
            BackendException(BackendError(429, null, retryAfterMs = 60_000L), "slow down")
        }

        val failure = runCatching { retryingTransient(ServerKind.BACKEND) { flaky.attempt(currentTime) } }.exceptionOrNull()

        assertTrue("got $failure", failure is BackendException)
        assertEquals(listOf(0L), flaky.attemptsAt)
        assertEquals(0L, currentTime)
    }

    @Test
    fun `a 429 that says no time, and a 408, wait as any transient failure`() = runTest {
        val tooMany = Flaky(failures = 1) { MoodleWebserviceError.HttpStatus(429) }
        val timedOut = Flaky(failures = 1) { MoodleWebserviceError.HttpStatus(408) }

        retryingTransient { tooMany.attempt(currentTime) }
        val start = currentTime
        retryingTransient { timedOut.attempt(currentTime - start) }

        assertEquals(listOf(0L, 1_000L), tooMany.attemptsAt)
        assertEquals(listOf(0L, 1_000L), timedOut.attemptsAt)
    }

    @Test
    fun `a failure after the stored password went out is the last, whatever failed`() = runTest {
        var attempts = 0

        try {
            retryingTransient(ServerKind.COURSE_SELECTION) {
                attempts++
                throw PasswordSentFailure(SocketTimeoutException("the answer never came"))
            }
            fail("the failure should reach the caller")
        } catch (_: PasswordSentFailure) {
        }

        assertEquals("the school may count the lost answer as a refusal", 1, attempts)
        assertEquals(0L, currentTime)
    }

    @Test
    fun `an attempt that posted the password, then failed elsewhere, is the last`() = runTest {
        val latch = InMemoryStoredPasswordLatch()
        var posts = 0
        var attempts = 0

        val failure = runCatching {
            retryingTransient(ServerKind.COURSE_SELECTION) {
                attempts++
                latch.postAutomatically(latch.generation, "B11300001", "pw", { IllegalStateException() }, { IllegalStateException() }) { posts++ }
                throw SocketTimeoutException("the course list timed out after the sign-in")
            }
        }.exceptionOrNull()

        assertEquals(1, attempts)
        assertEquals(1, posts)
        assertTrue("$failure", failure is PasswordSentFailure)
    }

    @Test
    fun `the last attempt says it sent the password like the others`() = runTest {
        val latch = InMemoryStoredPasswordLatch()
        var attempts = 0

        val failure = runCatching {
            retryingTransient(ServerKind.SCORE_SYSTEM) {
                attempts++
                if (attempts == 4) latch.postAutomatically(latch.generation, "B11300001", "pw", { IllegalStateException() }, { IllegalStateException() }) { }
                throw SocketTimeoutException("timeout $attempts")
            }
        }.exceptionOrNull()

        assertEquals(4, attempts)
        assertTrue("$failure", failure is PasswordSentFailure)
    }

    @Test
    fun `an attempt that posted nothing is still retried`() = runTest {
        val flaky = Flaky(failures = 1)

        assertEquals("answer", retryingTransient { flaky.attempt(currentTime) })
        assertEquals(listOf(0L, 1_000L), flaky.attemptsAt)
    }

    // --- the demo (#882): its requests are refused as offline, so it never waits ---------------

    @Test
    fun `under the demo a failure is final at once`() = runTest {
        ServerStatusTracker.enterDemoMode()
        try {
            val flaky = Flaky(failures = Int.MAX_VALUE)
            try {
                retryingTransient(ServerKind.MOODLE) { flaky.attempt(currentTime) }
                fail("the failure should reach the caller")
            } catch (_: SocketTimeoutException) {
            }
            assertEquals(listOf(0L), flaky.attemptsAt)
            assertNull(ServerStatusTracker.retrying.value[ServerKind.MOODLE])
        } finally {
            ServerStatusTracker.exitDemoMode()
        }
    }

    @Test
    fun `under the demo no network is said at once`() = runTest {
        ServerStatusTracker.enterDemoMode()
        try {
            assertEquals(false, NetworkWait({ currentTime }) { false }.online(listOf(ServerKind.MOODLE)))
            assertEquals(0L, currentTime)
        } finally {
            ServerStatusTracker.exitDemoMode()
        }
    }

    // --- the no-network check before a refresh ------------------------------------------------

    @Test
    fun `online at once asks nothing more`() = runTest {
        var checks = 0
        assertEquals(true, NetworkWait({ currentTime }) { checks++; true }.online())
        assertEquals(1, checks)
        assertEquals(0L, currentTime)
    }

    @Test
    fun `no network is checked again after 1 s, 3 s and 5 s before it is reported`() = runTest {
        val checkedAt = mutableListOf<Long>()
        val wait = NetworkWait({ currentTime }) { checkedAt += currentTime; false }

        assertEquals(false, wait.online(listOf(ServerKind.MOODLE)))

        assertEquals(listOf(0L, 1_000L, 4_000L, 9_000L), checkedAt)
        assertNull(ServerStatusTracker.retrying.value[ServerKind.MOODLE])
    }

    /** A probe left unanswered takes 3 s, and four of them on top of the waits held a pull for 21 s. */
    @Test
    fun `the looks' own time comes off the waits, so no network is said within 12 s`() = runTest {
        val checkedAt = mutableListOf<Long>()
        val wait = NetworkWait({ currentTime }) { checkedAt += currentTime; delay(3_000); false }

        assertEquals(false, wait.online())

        assertEquals(listOf(0L, 3_000L, 6_000L, 9_000L), checkedAt)
        assertEquals(12_000L, currentTime)
    }

    @Test
    fun `a network back within the waits goes on to the refresh`() = runTest {
        var online = false
        val wait = NetworkWait({ currentTime }) { online }
        val result = async { wait.online() }

        advanceTimeBy(2_000)
        online = true
        advanceUntilIdle()

        assertEquals(true, result.await())
        assertEquals(4_000L, currentTime)
    }

    @Test
    fun `the page's sources spin while it waits for the network`() = runTest {
        val wait = NetworkWait({ currentTime }) { false }
        val result = async { wait.online(listOf(ServerKind.MOODLE, ServerKind.BACKEND)) }

        runCurrent()
        assertEquals(1, ServerStatusTracker.retrying.value[ServerKind.MOODLE])
        assertEquals(1, ServerStatusTracker.retrying.value[ServerKind.BACKEND])

        assertFalse(result.await()!!)
        assertTrue(ServerStatusTracker.retrying.value.isEmpty())
    }

    @Test
    fun `a second refresh while one waits starts no second wait, and hurries the first`() = runTest {
        val checkedAt = mutableListOf<Long>()
        val wait = NetworkWait({ currentTime }) { checkedAt += currentTime; false }
        val first = async { wait.online() }
        advanceTimeBy(500)

        RetryWaits.hurry()
        assertNull("the second caller leaves it to the first", wait.online())
        runCurrent()

        // The second caller's own look, then the first one's, hurried out of its 1 s wait.
        assertEquals(listOf(0L, 500L, 500L), checkedAt)
        assertEquals(false, first.await())
        assertEquals("the first goes on with its 3 s and 5 s waits", listOf(0L, 500L, 500L, 3_500L, 8_500L), checkedAt)
    }

    /** No network as a wait ends: nothing goes out, and the next wait goes on (#883). */
    @Test
    fun `a turn that may not ask goes by, and the next one asks`() = runTest {
        val flaky = Flaky(failures = 1)

        assertEquals("answer", retryingTransient(mayAsk = { currentTime >= 4_000L }) { flaky.attempt(currentTime) })

        assertEquals(listOf(0L, 4_000L), flaky.attemptsAt)
    }

    @Test
    fun `with no turn that may ask, the failure comes after the last wait`() = runTest {
        val flaky = Flaky(failures = 1)

        val failure = runCatching { retryingTransient(ServerKind.MOODLE, mayAsk = { false }) { flaky.attempt(currentTime) } }.exceptionOrNull()

        assertTrue("$failure", failure is SocketTimeoutException)
        assertEquals(9_000L, currentTime)
        assertEquals(listOf(0L), flaky.attemptsAt)
        assertNull(ServerStatusTracker.retrying.value[ServerKind.MOODLE])
    }

    /** The page or the account that asked has gone. */
    @Test
    fun `a turn that throws the failure ends the retries`() = runTest {
        val flaky = Flaky(failures = 1)

        val failure = runCatching { retryingTransient(mayAsk = { throw it }) { flaky.attempt(currentTime) } }.exceptionOrNull()

        assertTrue("$failure", failure is SocketTimeoutException)
        assertEquals(1_000L, currentTime)
        assertEquals(listOf(0L), flaky.attemptsAt)
    }

    // --- a page that shows its failure itself (#884) ----------------------------------------

    @Test
    fun `a page's read is asked again with a network alone, and while the page wants it`() = runTest {
        val flaky = Flaky(failures = 2)
        val answer = retryingForPage(isOnline = { currentTime >= 4_000L }, isWanted = { true }) { flaky.attempt(currentTime) }
        assertEquals("answer", answer)
        assertEquals(listOf(0L, 4_000L, 9_000L), flaky.attemptsAt)

        val unwanted = Flaky(failures = 2)
        val failure = runCatching { retryingForPage(isOnline = { true }, isWanted = { false }) { unwanted.attempt(currentTime) } }.exceptionOrNull()
        assertTrue("$failure", failure is SocketTimeoutException)
        assertEquals(1, unwanted.attemptsAt.size)
    }

    @Test
    fun `a page's read that posted the password fails at once, with the failure as it was met`() = runTest {
        var posts = 0
        val failure = runCatching {
            retryingForPage(isOnline = { true }, isWanted = { true }) {
                posts++
                currentCoroutineContext()[PasswordAttempt]?.sentPassword = true // as a post marks it
                throw NtustScoreError.InvalidResponse(503)
            }
        }.exceptionOrNull()

        assertTrue("$failure", failure is NtustScoreError.InvalidResponse)
        assertEquals(1, posts)
        assertEquals(0L, currentTime)
    }

    /** The server said when to come back, whichever status it said it with (#928). */
    @Test
    fun `a 503 is asked again no sooner than its Retry-After, and one that asks for a minute ends the retries`() = runTest {
        val short = Flaky(failures = 1) { SsoLoginError.HttpStatus(503, retryAfterMs = 4_000L) }
        assertEquals("answer", retryingTransient { short.attempt(currentTime) })
        assertEquals(listOf(0L, 4_000L), short.attemptsAt)

        val long = Flaky(failures = Int.MAX_VALUE) { NtustScoreError.InvalidResponse(503, retryAfterMs = 60_000L) }
        val failure = runCatching { retryingTransient { long.attempt(currentTime) } }.exceptionOrNull()
        assertTrue("got $failure", failure is NtustScoreError.InvalidResponse)
        assertEquals(1, long.attemptsAt.size)
        assertEquals(4_000L, currentTime)
    }
}
