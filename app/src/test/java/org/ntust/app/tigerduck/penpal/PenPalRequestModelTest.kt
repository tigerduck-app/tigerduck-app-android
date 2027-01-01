package org.ntust.app.tigerduck.penpal

import android.app.Application
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.penpal.PenPalCodeState.Status
import org.ntust.app.tigerduck.penpal.PenPalRefreshTest.Companion.NOW
import org.ntust.app.tigerduck.penpal.PenPalRefreshTest.Companion.listed
import org.ntust.app.tigerduck.penpal.PenPalRequestModel.Step
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.io.IOException

/** The student who read a pairing code, as iOS's PenPalRequest answers the backend (PenPalPairing.swift:224-331). */
@OptIn(ExperimentalCoroutinesApi::class)
class PenPalRequestModelTest {

    private val backend = FakePenPalBackend()
    private var blocked: PenPalPairingFailure? = null
    private val refreshed = mutableListOf<SignIn>()
    private val series = SignInSeries()
    private val signIn = series.current

    private fun request(scope: CoroutineScope) = PenPalRequestModel(
        backend = backend,
        blocked = { blocked },
        refresh = { refreshed += it },
        scope = scope,
    )

    private fun test(body: suspend TestScope.() -> Unit) = runTest(UnconfinedTestDispatcher()) { body() }

    private fun state(status: Status, student: PenPalStudent? = null, penPal: ListedPenPal? = null) =
        PenPalCodeState(status, NOW.plusSeconds(600), student, penPal)

    private fun looking(status: Status, student: PenPalStudent? = null, penPal: ListedPenPal? = null) =
        backend.answer("look $CODE") { state(status, student, penPal) }

    private fun asking(status: Status) = backend.answer("ask $CODE") { state(status) }

    /** A request showing whose the code is, read with one look. */
    private suspend fun TestScope.confirming(): PenPalRequestModel {
        looking(Status.WAITING, OWNER)
        return request(this).also { it.opened(CODE, signIn) }
    }

    /** A request whose invite went, waiting for the code's owner. */
    private suspend fun TestScope.waiting(): PenPalRequestModel {
        val request = confirming()
        asking(Status.ASKED)
        request.invite()
        return request
    }

    @Test
    fun `a device that cannot pair says so for a code read, and asks the backend nothing`() = test {
        for (failure in listOf(
            PenPalPairingFailure.DEMO, PenPalPairingFailure.FDROID, PenPalPairingFailure.SIGNED_OUT, PenPalPairingFailure.NEEDS_SYNC,
        )) {
            blocked = failure
            val request = request(this)

            request.opened(CODE, signIn)

            assertEquals("$failure", Step.Failed(failure), request.step.value)
            assertFalse(request.isBusy.value)
        }
        assertTrue(backend.requests.isEmpty())
    }

    @Test
    fun `a code read shows whose it is, and asks only on the invite`() = test {
        val request = confirming()

        assertEquals(Step.Confirm(OWNER), request.step.value)
        assertFalse(request.isIdle)
        assertEquals(listOf("look $CODE"), backend.requests)
        // Only the wait polls.
        request.poll()
        assertEquals(1, backend.requests.size)

        asking(Status.ASKED)
        request.invite()
        assertEquals(Step.Waiting(OWNER), request.step.value)
        assertEquals(listOf("look $CODE", "ask $CODE"), backend.requests)
        // Asked once: a second invite sends nothing.
        request.invite()
        assertEquals(2, backend.requests.size)
    }

    @Test
    fun `a request reads its own code, short of a failure`() = test {
        val request = waiting()
        assertTrue(request.reads(CODE))
        assertFalse(request.reads("123456789ABCDEFGHJKMNPQRST"))

        looking(Status.REFUSED)
        request.poll()
        assertFalse(request.reads(CODE))
        request.cancel()
        assertFalse(request.reads(CODE))
    }

    @Test
    fun `a look the backend refuses says why`() = test {
        val expected = listOf(
            PenPalRefusedException(PenPalRefusal.CODE_NOT_FOUND, 404) to PenPalPairingFailure.CODE_GONE,
            PenPalRefusedException(PenPalRefusal.OWN_CODE, 409) to PenPalPairingFailure.OWN_CODE,
            PenPalRefusedException(PenPalRefusal.TOO_MANY_CODES, 429) to PenPalPairingFailure.TOO_MANY_TRIES,
            IOException("offline") to PenPalPairingFailure.UNREACHABLE,
        )
        for ((error, failure) in expected) {
            backend.answer("look $CODE") { throw error }
            val request = request(this)

            request.opened(CODE, signIn)

            assertEquals("$error", Step.Failed(failure), request.step.value)
            assertFalse(request.isBusy.value)
        }
        assertTrue(refreshed.isEmpty())
    }

    @Test
    fun `a look of a code gone, or of no one's, says the code is gone`() = test {
        for (answer in listOf(state(Status.GONE), state(Status.WAITING, student = null))) {
            backend.answer("look $CODE") { answer }
            val request = request(this)

            request.opened(CODE, signIn)

            assertEquals("$answer", Step.Failed(PenPalPairingFailure.CODE_GONE), request.step.value)
        }
    }

    @Test
    fun `a code this student had asked with already resumes the wait, its owner unnamed, as the backend names no one`() = test {
        backend.answer("look $CODE") { state(Status.ASKED) }
        val request = request(this)

        request.opened(CODE, signIn)
        assertEquals(Step.Waiting(null), request.step.value)

        looking(Status.ASKED)
        request.poll()
        assertEquals(Step.Waiting(null), request.step.value)
        backend.answer("withdraw $CODE") { }
        request.cancel()
        assertEquals(1, backend.count("withdraw $CODE"))
    }

    @Test
    fun `an invite the backend refuses says why, and the code stays theirs`() = test {
        val expected = mapOf(
            PenPalRefusal.CODE_NOT_FOUND to PenPalPairingFailure.CODE_GONE,
            PenPalRefusal.ALREADY_PEN_PALS to PenPalPairingFailure.ALREADY,
            PenPalRefusal.SYNC_OFF to PenPalPairingFailure.NEEDS_SYNC,
            PenPalRefusal.PEN_PAL_UNAVAILABLE to PenPalPairingFailure.OTHER_SYNC_OFF,
            PenPalRefusal.PEN_PAL_LIMIT to PenPalPairingFailure.LIMIT,
            PenPalRefusal.TOO_MANY_CODES to PenPalPairingFailure.TOO_MANY_TRIES,
        )
        for ((refusal, failure) in expected) {
            val request = confirming()
            backend.answer("ask $CODE") { throw PenPalRefusedException(refusal, 409) }

            request.invite()

            assertEquals("$refusal", Step.Failed(failure), request.step.value)
        }
        // An ask the owner already refused, answered as such.
        val request = confirming()
        asking(Status.REFUSED)
        request.invite()
        assertEquals(Step.Failed(PenPalPairingFailure.REFUSED), request.step.value)
        assertTrue(refreshed.isEmpty())
        assertEquals(0, backend.count("withdraw $CODE"))
    }

    @Test
    fun `the wait reads the request until it pairs, then the list is read`() = test {
        val request = waiting()

        looking(Status.ASKED)
        request.poll()
        assertEquals(Step.Waiting(OWNER), request.step.value)
        // No answer keeps the wait: the backend ends a request it has not been asked about for 10 s.
        backend.answer("look $CODE") { throw IOException("offline") }
        request.poll()
        assertEquals(Step.Waiting(OWNER), request.step.value)

        looking(Status.PAIRED, OWNER, listed())
        request.poll()
        assertEquals(Step.Paired, request.step.value)
        assertEquals(listOf(signIn), refreshed)
        assertEquals(0, backend.count("withdraw $CODE"))
    }

    @Test
    fun `leaving once paired keeps the pairing, which the list was read for`() = test {
        val request = waiting()
        looking(Status.PAIRED, OWNER, listed())
        request.poll()

        request.cancel()

        assertTrue(request.isIdle)
        assertEquals(listOf(signIn), refreshed)
        assertEquals(0, backend.count("withdraw $CODE"))
    }

    @Test
    fun `a pairing whose pen pal is gone already says the code is gone`() = test {
        val request = waiting()
        looking(Status.PAIRED, OWNER, penPal = null)

        request.poll()

        assertEquals(Step.Failed(PenPalPairingFailure.CODE_GONE), request.step.value)
        assertTrue(refreshed.isEmpty())
    }

    @Test
    fun `a refusal while waiting says so`() = test {
        val request = waiting()
        looking(Status.REFUSED)
        request.poll()
        assertEquals(Step.Failed(PenPalPairingFailure.REFUSED), request.step.value)

        val gone = waiting()
        backend.answer("look $CODE") { throw PenPalRefusedException(PenPalRefusal.CODE_NOT_FOUND, 404) }
        gone.poll()
        assertEquals(Step.Failed(PenPalPairingFailure.CODE_GONE), gone.step.value)

        // Leaving a failure takes nothing back.
        request.cancel()
        gone.cancel()
        assertEquals(0, backend.count("withdraw $CODE"))
    }

    @Test
    fun `leaving the wait takes the request back, and leaving the confirmation sends nothing`() = test {
        val confirming = confirming()
        confirming.cancel()
        assertTrue(confirming.isIdle)
        assertEquals(listOf("look $CODE"), backend.requests)

        val waiting = waiting()
        backend.answer("withdraw $CODE") { }
        waiting.cancel()
        assertTrue(waiting.isIdle)
        assertNull(waiting.step.value)
        assertEquals(1, backend.count("withdraw $CODE"))
        // Gone: no poll after it.
        waiting.poll()
        assertEquals(2, backend.count("look $CODE"))
    }

    @Test
    fun `an answer that comes after the student left changes nothing, and the code can be read again`() = test {
        val request = request(this)
        val late = CompletableDeferred<PenPalCodeState>()
        backend.answer("look $CODE") { late.await() }
        val first = launch { request.opened(CODE, signIn) }
        assertTrue(request.isBusy.value)
        assertFalse(request.isIdle)

        request.cancel()
        assertTrue(request.isIdle)
        looking(Status.WAITING, OWNER)
        request.opened(CODE, signIn)
        assertEquals(Step.Confirm(OWNER), request.step.value)

        late.complete(state(Status.GONE))
        first.join()
        assertEquals(Step.Confirm(OWNER), request.step.value)
        assertFalse(request.isBusy.value)
    }

    @Test
    fun `a sign-out ends the wait without a request, and a code read under it opens nothing`() = test {
        val request = waiting()
        val sent = backend.requests.size

        series.end()
        request.poll()
        assertTrue(request.isIdle)
        request.opened(CODE, signIn)
        assertTrue(request.isIdle)
        assertEquals(sent, backend.requests.size)
    }

    @Test
    fun `an answer that lands once the sign-in has ended leaves, with nothing taken back`() = test {
        val request = confirming()
        val late = CompletableDeferred<PenPalCodeState>()
        backend.answer("ask $CODE") { late.await() }
        val inviting = launch { request.invite() }
        assertTrue(request.isBusy.value)

        series.end()
        late.complete(state(Status.ASKED))
        inviting.join()

        assertTrue(request.isIdle)
        assertEquals(0, backend.count("withdraw $CODE"))
    }

    @Test
    fun `an ask the student left while it was under way is taken back once it lands`() = test {
        val request = confirming()
        val late = CompletableDeferred<PenPalCodeState>()
        backend.answer("ask $CODE") { late.await() }
        val inviting = launch { request.invite() }

        // A newer code or link took its place.
        request.cancel()
        assertEquals(0, backend.count("withdraw $CODE"))
        backend.answer("withdraw $CODE") { }
        late.complete(state(Status.ASKED))
        inviting.join()

        assertTrue(request.isIdle)
        assertEquals(1, backend.count("withdraw $CODE"))
    }

    // --- A student's link, which stays until they reset it (tigerduck-app#1342) ---

    private fun linked(status: Status, student: PenPalStudent? = null, penPal: ListedPenPal? = null) =
        PenPalCodeState(status, expiresAt = null, student, penPal, persistent = true)

    private fun lookingAtLink(status: Status, student: PenPalStudent? = null, penPal: ListedPenPal? = null) =
        backend.answer("look $CODE") { linked(status, student, penPal) }

    /** A request with a link whose owner was shown; its ask is answered with [then] at the look after it. */
    private suspend fun TestScope.invitingByLink(then: suspend () -> PenPalCodeState): PenPalRequestModel {
        lookingAtLink(Status.WAITING, OWNER)
        val request = request(this).also { it.opened(CODE, signIn) }
        backend.answer("ask $CODE") { linked(Status.ASKED) }
        backend.answer("look $CODE", then)
        request.invite()
        return request
    }

    @Test
    fun `an ask by link leaves the request behind, waits for nobody and takes nothing back`() = test {
        val request = invitingByLink { linked(Status.ASKED) }

        assertEquals(Step.Sent, request.step.value)
        request.poll()
        request.cancel()

        assertEquals(listOf("look $CODE", "ask $CODE", "look $CODE"), backend.requests)
        assertTrue(refreshed.isEmpty())
    }

    @Test
    fun `an ask by link of a student who had asked too pairs at once, and the list is read`() = test {
        val request = invitingByLink { linked(Status.PAIRED, OWNER, listed()) }

        assertEquals(Step.Paired, request.step.value)
        assertEquals(listOf(signIn), refreshed)
    }

    @Test
    fun `an ask by link whose second look fails was sent all the same`() = test {
        assertEquals(Step.Sent, invitingByLink { throw IOException("offline") }.step.value)
    }

    @Test
    fun `a link read over a request that stands shows its owner again, as asking again tells them again`() = test {
        lookingAtLink(Status.ASKED, OWNER)
        val request = request(this)

        request.opened(CODE, signIn)

        assertEquals(Step.Confirm(OWNER), request.step.value)
    }

    @Test
    fun `a link of a pen pal says they are one already, never that it paired them now`() = test {
        lookingAtLink(Status.PAIRED, OWNER, listed())
        val request = request(this)

        request.opened(CODE, signIn)

        assertEquals(Step.Failed(PenPalPairingFailure.ALREADY), request.step.value)
        assertTrue(refreshed.isEmpty())
    }

    @Test
    fun `an ask by link the student left while it was under way is not taken back`() = test {
        lookingAtLink(Status.WAITING, OWNER)
        val request = request(this).also { it.opened(CODE, signIn) }
        val late = CompletableDeferred<PenPalCodeState>()
        backend.answer("ask $CODE") { late.await() }
        backend.answer("look $CODE") { linked(Status.ASKED) }
        val inviting = launch { request.invite() }

        request.cancel()
        late.complete(linked(Status.ASKED))
        inviting.join()

        assertTrue(request.isIdle)
        assertEquals(0, backend.count("withdraw $CODE"))
    }

    internal companion object {
        const val CODE = "0123456789ABCDEFGHJKMNPQRS"
        val OWNER = PenPalStudent("B11300009", "王小明")
    }
}

/** What the requester logs: a failure's class, never the code, a secret for its 10 minutes. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class PenPalRequestLogTest {
    @Test
    fun `a failed read or take-back logs the failure's class, never the code`() = runTest(UnconfinedTestDispatcher()) {
        val code = PenPalRequestModelTest.CODE
        val backend = FakePenPalBackend()
        val request = PenPalRequestModel(backend, { null }, {}, this)
        backend.answer("look $code") { PenPalCodeState(Status.WAITING, NOW, PenPalRequestModelTest.OWNER, null) }
        backend.answer("ask $code") { PenPalCodeState(Status.ASKED, NOW, null, null) }
        request.opened(code, SignInSeries().current)
        request.invite()
        ShadowLog.clear()

        backend.answer("look $code") { throw IOException("look of $code failed") }
        request.poll()
        backend.answer("withdraw $code") { throw IOException("withdraw of $code failed") }
        request.cancel()

        val lines = ShadowLog.getLogsForTag("PenPalRequest")
        assertEquals(listOf("pairing request read failed: IOException", "pairing request not withdrawn: IOException"), lines.map { it.msg })
        assertTrue(lines.all { it.throwable == null })
    }
}
