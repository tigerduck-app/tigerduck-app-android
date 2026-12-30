package org.ntust.app.tigerduck.penpal

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.auth.NotSignedInException
import org.ntust.app.tigerduck.network.backend.BackendError
import org.ntust.app.tigerduck.network.backend.BackendException
import org.ntust.app.tigerduck.penpal.PenPalCodeState.Status
import org.ntust.app.tigerduck.penpal.PenPalRefreshTest.Companion.NOW
import org.ntust.app.tigerduck.penpal.PenPalRefreshTest.Companion.listed
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.MING
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInSeries
import java.io.IOException
import java.time.Duration
import java.time.Instant

/** The student showing a pairing code, as iOS's PenPalCodeModel answers the backend (PenPalPairing.swift:87-219). */
@OptIn(ExperimentalCoroutinesApi::class)
class PenPalCodeModelTest {

    private val backend = FakePenPalBackend()
    private var blocked: PenPalPairingFailure? = null
    private val refreshed = mutableListOf<SignIn>()
    private val named = mutableListOf<Triple<String, String, SignIn>>()
    private var now = NOW
    private val series = SignInSeries()
    private val signIn = series.current

    private fun model(scope: CoroutineScope, demo: Boolean = false) = PenPalCodeModel(
        signIn = signIn,
        studentId = "B11300000",
        backend = backend,
        blocked = { blocked },
        demoAccount = demo,
        refresh = { refreshed += it },
        naming = { id, nickname, by -> named += Triple(id, nickname, by) },
        clock = { now },
        scope = scope,
    )

    private fun test(body: suspend TestScope.() -> Unit) = runTest(UnconfinedTestDispatcher()) { body() }

    private fun issuing(id: String = CODE_ID) =
        backend.answer("issue") { IssuedPenPalCode(id, CODE, LINK, NOW.plus(Duration.ofMinutes(10))) }

    private fun reading(status: Status, student: PenPalStudent? = null, penPal: ListedPenPal? = null, id: String = CODE_ID) =
        backend.answer("code $id") { PenPalCodeState(status, NOW.plus(Duration.ofMinutes(10)), student, penPal) }

    private fun refused(refusal: PenPalRefusal, status: Int = 409) = PenPalRefusedException(refusal, status)

    /** A model showing the code [CODE_ID], the owner's name read. */
    private suspend fun TestScope.showing(demo: Boolean = false): PenPalCodeModel {
        issuing()
        backend.answer("owner") { PenPalStudent("B11300000", "王小華") }
        return model(this, demo).also { it.poll() }
    }

    @Test
    fun `the first poll issues a code and reads the owner's name, once`() = test {
        val model = showing()

        assertEquals(PenPalCodeModel.Code(CODE_ID, LINK, NOW.plus(Duration.ofMinutes(10))), model.state.value.code)
        assertEquals(PenPalStudent("B11300000", "王小華"), model.state.value.owner)
        assertNull(model.state.value.failure)

        reading(Status.GONE)
        model.poll()
        issuing(SECOND_ID)
        model.poll()

        assertEquals(SECOND_ID, model.state.value.code?.id)
        assertEquals("王小華", model.state.value.owner?.name)
        assertEquals(listOf("issue", "owner", "code $CODE_ID", "issue"), backend.requests)
    }

    @Test
    fun `the owner is the student ID alone until the name is read, and a failed read is tried with the next code`() = test {
        val model = model(this)
        assertEquals(PenPalStudent("B11300000", null), model.state.value.owner)

        issuing()
        backend.answer("owner") { throw IOException("offline") }
        model.poll()
        assertEquals(PenPalStudent("B11300000", null), model.state.value.owner)
        assertEquals(CODE_ID, model.state.value.code?.id)

        reading(Status.GONE)
        model.poll()
        issuing(SECOND_ID)
        backend.answer("owner") { PenPalStudent("B11300000", null) }
        model.poll()
        reading(Status.GONE, id = SECOND_ID)
        model.poll()
        issuing()
        model.poll()

        assertEquals("a school with no name for them is read once too", 2, backend.count("owner"))
    }

    @Test
    fun `after a code that cannot be issued the next poll waits 4 seconds, then 8, 16 and 32, and 2 again once one is`() = test {
        val model = model(this)
        assertEquals(2_000L, model.pollDelayMillis)
        for (wait in listOf(4_000L, 8_000L, 16_000L, 32_000L, 32_000L)) {
            backend.answer("issue") { throw IOException("offline") }
            model.poll()
            assertEquals(wait, model.pollDelayMillis)
        }

        issuing()
        backend.answer("owner") { PenPalStudent("B11300000", "王小華") }
        model.poll()
        assertEquals(2_000L, model.pollDelayMillis)

        // A code on screen is read at the usual pace, whatever a read meets.
        backend.answer("code $CODE_ID") { throw IOException("offline") }
        model.poll()
        assertEquals(2_000L, model.pollDelayMillis)
    }

    @Test
    fun `a device that may not pair is told so without a request`() = test {
        for (failure in listOf(PenPalPairingFailure.NEEDS_SYNC, PenPalPairingFailure.FDROID, PenPalPairingFailure.SIGNED_OUT)) {
            blocked = failure
            val model = model(this)
            model.poll()
            model.poll()

            assertEquals(failure, model.state.value.failure)
            assertNull(model.state.value.code)
            assertFalse(model.mayPairNow)
        }
        assertTrue(backend.requests.isEmpty())
    }

    @Test
    fun `once the failure is dismissed and the device may pair, the next poll issues a code`() = test {
        blocked = PenPalPairingFailure.NEEDS_SYNC
        val model = model(this)
        model.poll()

        blocked = null
        assertTrue(model.mayPairNow)
        model.dismissFailure()
        issuing()
        backend.answer("owner") { PenPalStudent("B11300000", "王小華") }
        model.poll()

        assertNull(model.state.value.failure)
        assertEquals(CODE_ID, model.state.value.code?.id)
    }

    @Test
    fun `the demo shows its own link, a new one every ten minutes, and sends nothing`() = test {
        blocked = PenPalPairingFailure.DEMO
        val model = model(this, demo = true)
        model.poll()
        val first = model.state.value.code!!

        assertEquals(PenPalLink.DEMO, first.link)
        assertEquals(NOW.plus(Duration.ofMinutes(10)), first.expiresAt)
        assertNull(model.state.value.failure)

        now = NOW.plus(Duration.ofMinutes(9))
        model.poll()
        assertEquals(first, model.state.value.code)

        now = NOW.plus(Duration.ofMinutes(10))
        model.poll()
        val second = model.state.value.code!!
        assertNotEquals(first.id, second.id)
        assertEquals(now.plus(Duration.ofMinutes(10)), second.expiresAt)

        assertNull("the demo's code is never taken back", model.close())
        assertTrue(backend.requests.isEmpty())
    }

    @Test
    fun `a waiting code shows no one, an asked one who asked`() = test {
        val model = showing()
        val asker = PenPalStudent("B11300009", "王小明")

        reading(Status.ASKED, asker)
        model.poll()
        assertEquals(asker, model.state.value.asker)

        reading(Status.WAITING)
        model.poll()
        assertNull(model.state.value.asker)
    }

    @Test
    fun `a paired code shows the pen pal and reads the list, and polls no more`() = test {
        val model = showing()
        reading(Status.PAIRED, PenPalStudent("B11300009", "王小明"), listed())
        model.poll()

        assertEquals(PairedPenPal(MING, PenPalStudent("B11300009", "王小明")), model.state.value.paired)
        assertNull(model.state.value.asker)
        assertEquals(listOf(signIn), refreshed)

        model.poll()
        assertEquals(1, backend.count("code $CODE_ID"))
        assertNull("a paired code is not taken back", model.close())
        assertEquals(0, backend.count("take-back $CODE_ID"))
    }

    @Test
    fun `a pairing ended already, a code gone, refused or not found are forgotten, and the next poll issues anew`() = test {
        val ends = listOf<suspend () -> Any?>(
            { PenPalCodeState(Status.PAIRED, null, null, penPal = null) },
            { PenPalCodeState(Status.GONE, null, null, null) },
            { PenPalCodeState(Status.REFUSED, null, null, null) },
            { throw refused(PenPalRefusal.CODE_NOT_FOUND, 404) },
        )
        for (end in ends) {
            val model = showing()
            backend.answer("code $CODE_ID", end)
            model.poll()
            assertNull(model.state.value.code)
            assertNull(model.state.value.paired)
            assertNull(model.state.value.failure)

            issuing(SECOND_ID)
            model.poll()
            assertEquals(SECOND_ID, model.state.value.code?.id)
        }
        assertTrue(refreshed.isEmpty())
    }

    @Test
    fun `a failed read keeps the code, and the next poll reads it again`() = test {
        val model = showing()
        backend.answer("code $CODE_ID") { throw IOException("offline") }
        model.poll()

        assertEquals(CODE_ID, model.state.value.code?.id)
        assertNull(model.state.value.failure)
        reading(Status.WAITING)
        model.poll()
        assertEquals(2, backend.count("code $CODE_ID"))
        assertEquals(1, backend.count("issue"))
    }

    @Test
    fun `a code that could not be issued says so, and the next poll tries again`() = test {
        val model = model(this)
        backend.answer("issue") { throw IOException("offline") }
        model.poll()
        assertEquals(PenPalPairingFailure.UNREACHABLE, model.state.value.failure)
        backend.answer("issue") { throw refused(PenPalRefusal.TOO_MANY_CODES) }
        model.poll()
        assertEquals(PenPalPairingFailure.TOO_MANY_TRIES, model.state.value.failure)

        issuing()
        backend.answer("owner") { PenPalStudent("B11300000", "王小華") }
        model.poll()
        assertEquals(CODE_ID, model.state.value.code?.id)
        assertNull(model.state.value.failure)

        val limited = model(this)
        backend.answer("issue") { throw refused(PenPalRefusal.PEN_PAL_LIMIT) }
        limited.poll()
        limited.poll()
        assertEquals(PenPalPairingFailure.LIMIT, limited.state.value.failure)
        assertEquals("a refusal stops the polls until it is dismissed", 4, backend.count("issue"))
    }

    @Test
    fun `accept pairs, and reads the list`() = test {
        val model = showing()
        reading(Status.ASKED, PenPalStudent("B11300009", "王小明"))
        model.poll()
        backend.answer("accept $CODE_ID") { listed() }
        model.accept()

        assertEquals(PairedPenPal(MING, PenPalStudent("B11300009", "王小明")), model.state.value.paired)
        assertFalse(model.state.value.isAnswering)
        assertEquals(listOf(signIn), refreshed)
    }

    /** The request still stands on the backend, so the student can try again, until a read says otherwise. */
    @Test
    fun `an accept with no answer keeps the request asking, under the failure until it is dismissed`() = test {
        val model = showing()
        val asker = PenPalStudent("B11300009", "王小明")
        reading(Status.ASKED, asker)
        model.poll()
        backend.answer("accept $CODE_ID") { throw IOException("offline") }
        model.accept()

        assertEquals(asker, model.state.value.asker)
        assertEquals(PenPalPairingFailure.UNREACHABLE, model.state.value.failure)
        assertFalse(model.state.value.isAnswering)

        // Offline still or back online, the failure stays over the request until dismissed.
        backend.answer("code $CODE_ID") { throw IOException("offline") }
        model.poll()
        assertEquals(PenPalPairingFailure.UNREACHABLE, model.state.value.failure)
        reading(Status.ASKED, asker)
        model.poll()
        assertEquals(PenPalPairingFailure.UNREACHABLE, model.state.value.failure)
        model.dismissFailure()
        assertEquals(asker, model.state.value.asker)
        assertNull(model.state.value.failure)

        backend.answer("accept $CODE_ID") { listed() }
        model.accept()
        assertEquals(PairedPenPal(MING, asker), model.state.value.paired)
        assertNull(model.state.value.failure)
    }

    @Test
    fun `a request that ended while its accept's failure stood takes the failure with it`() = test {
        val model = showing()
        reading(Status.ASKED, PenPalStudent("B11300009", "王小明"))
        model.poll()
        backend.answer("accept $CODE_ID") { throw IOException("offline") }
        model.accept()
        reading(Status.WAITING, null)
        model.poll()

        assertNull(model.state.value.asker)
        assertNull(model.state.value.failure)
    }

    @Test
    fun `accept with no one asking sends nothing`() = test {
        val model = showing()
        model.accept()
        assertEquals(0, backend.count("accept $CODE_ID"))
    }

    @Test
    fun `an accept whose request left forgets the code without a word`() = test {
        val model = showing()
        reading(Status.ASKED, PenPalStudent("B11300009", "王小明"))
        model.poll()
        backend.answer("accept $CODE_ID") { throw refused(PenPalRefusal.REQUEST_GONE) }
        model.accept()

        assertNull(model.state.value.code)
        assertNull(model.state.value.asker)
        assertNull(model.state.value.failure)
    }

    @Test
    fun `an accept refused at the limit says so, and keeps the code`() = test {
        val model = showing()
        reading(Status.ASKED, PenPalStudent("B11300009", "王小明"))
        model.poll()
        backend.answer("accept $CODE_ID") { throw refused(PenPalRefusal.PEN_PAL_LIMIT) }
        model.accept()

        assertEquals(PenPalPairingFailure.LIMIT, model.state.value.failure)
        assertNull(model.state.value.asker)
        assertEquals(CODE_ID, model.state.value.code?.id)
        model.poll()
        assertEquals("no poll while the refusal shows", 1, backend.count("code $CODE_ID"))
    }

    @Test
    fun `no poll goes while an accept is answered, and a read that lands meanwhile is dropped`() = test {
        val model = showing()
        reading(Status.ASKED, PenPalStudent("B11300009", "王小明"))
        model.poll()
        val accepted = CompletableDeferred<ListedPenPal>()
        backend.answer("accept $CODE_ID") { accepted.await() }
        val accepting = launch { model.accept() }

        assertTrue(model.state.value.isAnswering)
        model.poll()
        assertEquals(1, backend.count("code $CODE_ID"))

        accepted.complete(listed())
        accepting.join()
        assertEquals(MING, model.state.value.paired?.id)
    }

    @Test
    fun `a poll while another is under way sends nothing, so one code is issued`() = test {
        val model = model(this)
        val issued = CompletableDeferred<IssuedPenPalCode>()
        backend.answer("issue") { issued.await() }
        backend.answer("owner") { PenPalStudent("B11300000", "王小華") }
        // As a rotation's new sheet polls while the old one's issue is still out.
        val first = launch { model.poll() }
        // Caught, so a second issue fails the test below rather than leaving the first one waiting.
        val second = runCatching { model.poll() }
        issued.complete(IssuedPenPalCode(CODE_ID, CODE, LINK, NOW.plus(Duration.ofMinutes(10))))
        first.join()
        second.getOrThrow()

        assertEquals(1, backend.count("issue"))
        assertEquals(CODE_ID, model.state.value.code?.id)
    }

    @Test
    fun `a read sent before an accept is dropped once the accept has answered`() = test {
        val model = showing()
        reading(Status.ASKED, PenPalStudent("B11300009", "王小明"))
        model.poll()
        val stale = CompletableDeferred<PenPalCodeState>()
        backend.answer("code $CODE_ID") { stale.await() }
        val polling = launch { model.poll() }
        backend.answer("accept $CODE_ID") { throw refused(PenPalRefusal.PEN_PAL_LIMIT) }
        model.accept()

        stale.complete(PenPalCodeState(Status.ASKED, null, PenPalStudent("B11300009", "王小明"), null))
        polling.join()
        assertEquals(PenPalPairingFailure.LIMIT, model.state.value.failure)
        assertNull(model.state.value.asker)

        val late = CompletableDeferred<PenPalCodeState>()
        model.dismissFailure()
        backend.answer("code $CODE_ID") { late.await() }
        val again = launch { model.poll() }
        backend.answer("take-back $CODE_ID") { }
        model.refuse()
        late.complete(PenPalCodeState(Status.ASKED, null, PenPalStudent("B11300009", "王小明"), null))
        again.join()
        assertNull("a read sent before the refusal shows no one", model.state.value.asker)
    }

    @Test
    fun `refuse takes the code back`() = test {
        val model = showing()
        reading(Status.ASKED, PenPalStudent("B11300009", "王小明"))
        model.poll()
        backend.answer("take-back $CODE_ID") { }
        model.refuse()

        assertNull(model.state.value.code)
        assertNull(model.state.value.asker)
        assertEquals(1, backend.count("take-back $CODE_ID"))
    }

    @Test
    fun `close takes the code back, and a code that fails to go back still closes`() = test {
        val model = showing()
        backend.answer("take-back $CODE_ID") { throw IOException("offline") }
        model.close()!!.join()

        assertEquals(1, backend.count("take-back $CODE_ID"))
        model.poll()
        assertEquals("a closed model polls no more", 0, backend.count("code $CODE_ID"))
    }

    @Test
    fun `a close during an accept waits for it, and takes back only a code that did not pair`() = test {
        for (pairs in listOf(true, false)) {
            val model = showing()
            reading(Status.ASKED, PenPalStudent("B11300009", "王小明"))
            model.poll()
            val accepted = CompletableDeferred<ListedPenPal>()
            backend.answer("accept $CODE_ID") { accepted.await() }
            val accepting = launch { model.accept() }

            // As a link closes the sheet: a take-back sent beside the accept would refuse its request.
            val closing = model.close()!!
            assertEquals(0, backend.count("take-back $CODE_ID"))

            if (pairs) {
                accepted.complete(listed())
            } else {
                backend.answer("take-back $CODE_ID") { }
                accepted.completeExceptionally(refused(PenPalRefusal.PEN_PAL_LIMIT))
            }
            accepting.join()
            closing.join()
            assertEquals("pairs $pairs", if (pairs) 0 else 1, backend.count("take-back $CODE_ID"))
            backend.requests.clear()
        }
    }

    @Test
    fun `a code issued after the close is taken back`() = test {
        val model = model(this)
        val issued = CompletableDeferred<IssuedPenPalCode>()
        backend.answer("issue") { issued.await() }
        backend.answer("take-back $CODE_ID") { }
        val polling = launch { model.poll() }

        assertNull("no code to take back yet", model.close())
        issued.complete(IssuedPenPalCode(CODE_ID, CODE, LINK, NOW.plus(Duration.ofMinutes(10))))
        polling.join()

        assertNull(model.state.value.code)
        assertEquals(listOf("issue", "take-back $CODE_ID"), backend.requests)
    }

    @Test
    fun `a code issued once the sign-in ended is taken back`() = test {
        val model = model(this)
        val issued = CompletableDeferred<IssuedPenPalCode>()
        backend.answer("issue") { issued.await() }
        backend.answer("take-back $CODE_ID") { throw NotSignedInException() }
        val polling = launch { model.poll() }

        series.end()
        issued.complete(IssuedPenPalCode(CODE_ID, CODE, LINK, NOW.plus(Duration.ofMinutes(10))))
        polling.join()

        assertNull(model.state.value.code)
        assertEquals(1, backend.count("take-back $CODE_ID"))
    }

    @Test
    fun `the nickname names the pen pal just paired, and nothing before`() = test {
        val model = showing()
        model.name("小明")
        assertTrue(named.isEmpty())

        reading(Status.PAIRED, PenPalStudent("B11300009", "王小明"), listed())
        model.poll()
        model.name("小明")
        assertEquals(listOf(Triple(MING, "小明", signIn)), named)
    }

    @Test
    fun `each refusal is the failure a screen tells, anything else unreachable`() {
        val expected = mapOf(
            PenPalRefusal.CODE_NOT_FOUND to PenPalPairingFailure.CODE_GONE,
            PenPalRefusal.REQUEST_GONE to PenPalPairingFailure.CODE_GONE,
            PenPalRefusal.SYNC_OFF to PenPalPairingFailure.NEEDS_SYNC,
            PenPalRefusal.PEN_PAL_UNAVAILABLE to PenPalPairingFailure.OTHER_SYNC_OFF,
            PenPalRefusal.ALREADY_PEN_PALS to PenPalPairingFailure.ALREADY,
            PenPalRefusal.PEN_PAL_LIMIT to PenPalPairingFailure.LIMIT,
            PenPalRefusal.OWN_CODE to PenPalPairingFailure.OWN_CODE,
            PenPalRefusal.TOO_MANY_CODES to PenPalPairingFailure.TOO_MANY_TRIES,
            PenPalRefusal.PEN_PAL_NOT_FOUND to PenPalPairingFailure.UNREACHABLE,
        )
        for ((refusal, failure) in expected) assertEquals("$refusal", failure, PenPalPairingFailure.of(refused(refusal)))
        for (error in listOf(IOException("offline"), BackendException(BackendError(500, null), "HTTP 500"), NotSignedInException())) {
            assertEquals("$error", PenPalPairingFailure.UNREACHABLE, PenPalPairingFailure.of(error))
        }
    }

    @Test
    fun `a pairing names the pen pal by the pairing and the student`() {
        assertEquals(PairedPenPal(MING, PenPalStudent("B11300009", "王小明")), PairedPenPal.of(listed()))
    }

    @Test
    fun `a code never shows its link in a log line`() {
        val code = PenPalCodeModel.Code(CODE_ID, LINK, NOW)
        assertFalse(code.toString().contains(CODE))
    }

    private companion object {
        const val CODE_ID = "5f0c6a8e-1b2d-4c3e-8f9a-0b1c2d3e4f50"
        const val SECOND_ID = "6a1d7b9f-2c3e-4d4f-9a0b-1c2d3e4f5061"
        const val CODE = "0123456789ABCDEFGHJKMNPQRS"
        const val LINK = "HTTPS://SHARE.TIGERDUCK.APP/PENPAL/$CODE"
    }
}
