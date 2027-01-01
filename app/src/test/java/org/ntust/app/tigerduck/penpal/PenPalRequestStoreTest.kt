package org.ntust.app.tigerduck.penpal

import android.content.Context
import kotlinx.coroutines.CompletableDeferred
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
import org.ntust.app.tigerduck.penpal.PenPalRefreshTest.Companion.listed
import org.ntust.app.tigerduck.penpal.PenPalRequestStore.Asked
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.HUA
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.MING
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.penPal
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.JvmContext
import java.io.IOException
import java.time.Instant

/** The requests that wait on either side, as iOS's PenPalRequestStore holds and answers them. */
@OptIn(ExperimentalCoroutinesApi::class)
class PenPalRequestStoreTest {

    private val context = JvmContext()
    private val backend = FakePenPalBackend()
    private val demoBlocks = DemoPenPalBlocks()
    private var blocked: PenPalPairingFailure? = null
    private val refreshed = mutableListOf<SignIn>()
    private val series = SignInSeries()
    private val signIn = series.current

    /** The store as a start of the app builds it. */
    private fun started() = PenPalRequestStore(
        context.getSharedPreferences("pen_pal_requests", Context.MODE_PRIVATE), backend, demoBlocks,
        covers = { it.isDemo }, blocked = { blocked }, refreshPenPals = { refreshed += it },
    )

    private val store = started()
    private val state get() = store.state.value

    private fun test(body: suspend TestScope.() -> Unit) = runTest(UnconfinedTestDispatcher()) { body() }

    private fun received(id: String, studentId: String, withdrawn: Boolean = false) =
        PenPalRequestLists.Received(id, PenPalStudent(studentId, "Name $studentId"), Instant.EPOCH, withdrawn)

    private val lin = received(MING, "B11300001")
    private val gone = received(HUA, "B11300002", withdrawn = true)
    private val toWen = PenPalRequestLists.Sent(PenPalStudent("B11300003", null), Instant.EPOCH)
    private val lists = PenPalRequestLists(listOf(lin, gone), listOf(toWen))

    private fun answering(requests: PenPalRequestLists = lists) = backend.answer("requests") { requests }

    private fun refusing(request: String, refusal: PenPalRefusal) =
        backend.answer(request) { throw PenPalRefusedException(refusal, 409) }

    /** The store with [lists] read. */
    private suspend fun read() {
        answering()
        assertTrue(store.load(signIn))
    }

    @Test
    fun `a read shows both lists, and a withdrawn request does not count as waiting`() = test {
        assertNull(state.requests)

        read()

        assertEquals(lists, state.requests)
        assertEquals(1, state.waiting)
    }

    @Test
    fun `the number that waits is there at the next start, before anything is read`() = test {
        read()

        assertEquals(1, started().state.value.waiting)
        assertNull("what a request says is held only while the app runs", started().state.value.requests)
    }

    @Test
    fun `the requests are read only when the list names others than the ones held`() = test {
        answering()
        assertTrue(store.listed(emptyList(), listOf(MING), signIn))
        assertEquals(lists, state.requests)

        assertFalse(store.listed(emptyList(), listOf(MING), signIn))
        store.listed(emptyList(), null, signIn)
        assertEquals(1, backend.count("requests"))

        answering(PenPalRequestLists(emptyList(), emptyList()))
        store.listed(emptyList(), emptyList(), signIn)
        assertEquals(2, backend.count("requests"))
        assertEquals(0, state.waiting)
    }

    /** The list is the newer of the two: what the read carries may have been withdrawn since. */
    @Test
    fun `a list that lands during a read has the requests read again`() = test {
        val late = CompletableDeferred<PenPalRequestLists>()
        backend.answer("requests") { late.await() }
        val reading = launch { store.load(signIn) }
        answering(PenPalRequestLists(emptyList(), emptyList()))

        store.listed(emptyList(), emptyList(), signIn)
        late.complete(lists)
        reading.join()

        assertEquals(PenPalRequestLists(emptyList(), emptyList()), state.requests)
        assertEquals(0, state.waiting)
    }

    @Test
    fun `a read that failed is made up for after the next list, changed or not`() = test {
        backend.answer("requests") { throw IOException("offline") }
        assertFalse(store.listed(emptyList(), listOf(MING), signIn))
        assertEquals("the dot shows all the same", 1, state.waiting)
        assertNull(state.requests)

        answering()
        store.listed(emptyList(), null, signIn)

        assertEquals(lists, state.requests)
    }

    @Test
    fun `a request sent to someone who is a pen pal now was accepted, so the lists are read again`() = test {
        val sent = PenPalRequestLists.Sent(PenPalStudent("B11300009", null), Instant.EPOCH)
        answering(PenPalRequestLists(emptyList(), listOf(sent)))
        store.load(signIn)
        answering(PenPalRequestLists(emptyList(), emptyList()))

        store.listed(listOf(penPal(MING)), null, signIn)

        assertEquals(emptyList<PenPalRequestLists.Sent>(), state.requests?.sent)
    }

    @Test
    fun `an ask by student ID goes, and the lists are read back`() = test {
        backend.answer("request B11300003") { null }
        answering()

        assertEquals(Asked.Sent, store.ask("B11300003", signIn))

        assertEquals(listOf("request B11300003", "requests"), backend.requests)
        assertEquals(listOf(signIn), refreshed)
    }

    @Test
    fun `an ask of a student who had asked too pairs at once`() = test {
        backend.answer("request B11300001") { listed() }
        answering(PenPalRequestLists(emptyList(), emptyList()))

        assertEquals(Asked.Paired, store.ask("B11300001", signIn))
        assertEquals(listOf(signIn), refreshed)
    }

    @Test
    fun `an ask refused says why, and nothing is asked while the device cannot pair`() = test {
        refusing("request B11300003", PenPalRefusal.REQUEST_LIMIT)
        assertEquals(Asked.Failed(PenPalPairingFailure.REQUEST_LIMIT), store.ask("B11300003", signIn))

        blocked = PenPalPairingFailure.NEEDS_SYNC
        assertEquals(Asked.Failed(PenPalPairingFailure.NEEDS_SYNC), store.ask("B11300003", signIn))

        assertEquals(1, backend.requests.size)
        assertEquals(emptyList<SignIn>(), refreshed)
    }

    @Test
    fun `an accept takes the request off at once and reads the pen pals again`() = test {
        read()
        backend.answer("accept $MING") { listed() }
        val late = CompletableDeferred<PenPalRequestLists>()
        backend.answer("requests") { late.await() }

        val accepting = launch { assertNull(store.accept(lin, signIn)) }

        assertEquals(listOf(gone), state.requests?.received)
        assertEquals(0, state.waiting)
        late.complete(PenPalRequestLists(listOf(gone), listOf(toWen)))
        accepting.join()
        assertEquals(listOf(signIn), refreshed)
    }

    @Test
    fun `a refusal and a withdrawal go by student ID, with the block where it is asked`() = test {
        read()
        val none = PenPalRequestLists(emptyList(), emptyList())
        backend.answer("refuse B11300001") { }
        backend.answer("refuse B11300002 blocking") { }
        backend.answer("withdraw-request B11300003") { }
        repeat(3) { answering(none) }

        assertNull(store.refuse(lin, blocking = false, signIn))
        assertNull(store.refuse(gone, blocking = true, signIn))
        assertNull(store.withdraw(toWen, signIn))

        assertEquals(
            listOf("refuse B11300001", "refuse B11300002 blocking", "withdraw-request B11300003"),
            backend.requests.filter { it != "requests" },
        )
    }

    /** Answered on another device, or withdrawn by its sender meanwhile: the lists then show what became of it. */
    @Test
    fun `an answer to a request that is gone is no failure`() = test {
        for (refusal in listOf(PenPalRefusal.REQUEST_GONE, PenPalRefusal.REQUEST_NOT_FOUND)) {
            read()
            refusing("accept $MING", refusal)
            answering(PenPalRequestLists(emptyList(), emptyList()))

            assertNull("$refusal", store.accept(lin, signIn))

            assertEquals(emptyList<PenPalRequestLists.Received>(), state.requests?.received)
        }
    }

    @Test
    fun `an answer that failed says why and leaves the request`() = test {
        read()
        refusing("accept $MING", PenPalRefusal.REQUEST_UNAVAILABLE)
        assertEquals(PenPalPairingFailure.REQUEST_UNAVAILABLE, store.accept(lin, signIn))
        backend.answer("refuse B11300001") { throw IOException("offline") }
        assertEquals(PenPalPairingFailure.UNREACHABLE, store.refuse(lin, blocking = false, signIn))

        assertEquals(lists, state.requests)
        assertEquals(emptySet<String>(), state.answering)
    }

    @Test
    fun `one answer goes at a time for a student, and others' meanwhile`() = test {
        read()
        val late = CompletableDeferred<Unit>()
        backend.answer("refuse B11300001") { late.await() }
        answering()
        backend.answer("withdraw-request B11300003") { }
        answering()

        val refusing = launch { store.refuse(lin, blocking = false, signIn) }
        assertEquals(setOf("B11300001"), state.answering)
        assertNull("a second tap sends nothing", store.accept(lin, signIn))
        assertNull(store.withdraw(toWen, signIn))

        assertEquals(0, backend.count("accept $MING"))
        assertEquals(1, backend.count("withdraw-request B11300003"))
        late.complete(Unit)
        refusing.join()
        assertEquals(emptySet<String>(), state.answering)
    }

    @Test
    fun `a read that began before a change is dropped`() = test {
        read()
        val late = CompletableDeferred<PenPalRequestLists>()
        backend.answer("requests") { late.await() }
        val reading = launch { store.load(signIn) }
        backend.answer("refuse B11300001") { }
        answering(PenPalRequestLists(listOf(gone), listOf(toWen)))
        store.refuse(lin, blocking = false, signIn)

        late.complete(lists)
        reading.join()

        assertEquals("the refused one stays away", listOf(gone), state.requests?.received)
    }

    @Test
    fun `a report that blocks ends the student's request, and one that does not leaves it`() = test {
        read()
        backend.answer("report B11300001") { }
        backend.answer("requests") { throw IOException("offline") }
        assertNull(store.report(PenPalReport("B11300001", PenPalReportReason.OTHER, "", block = false), signIn))
        assertEquals(lists, state.requests)

        backend.answer("report B11300001") { }
        backend.answer("requests") { throw IOException("offline") }
        assertNull(store.report(PenPalReport("B11300001", PenPalReportReason.HARASSMENT, "d", block = true), signIn))
        assertEquals(listOf(gone), state.requests?.received)
        assertEquals(listOf(signIn, signIn), refreshed)
        assertEquals(listOf(false, true), backend.reports.map { it.block })
    }

    @Test
    fun `a sign-out drops the requests, the number kept and an answer on its way`() = test {
        read()
        val late = CompletableDeferred<Unit>()
        backend.answer("refuse B11300001") { late.await() }
        val refusing = launch { assertNull(store.refuse(lin, blocking = false, signIn)) }

        series.end()
        store.forgetAccount()
        late.complete(Unit)
        refusing.join()

        assertEquals(PenPalRequestStore.State(), state)
        assertEquals(0, started().state.value.waiting)
        assertFalse(store.load(signIn))
        assertEquals(1, backend.count("requests"))
    }

    @Test
    fun `the demo's answers stay on this device`() = test {
        val demo = SignInSeries(demo = true).current
        store.show(lists, demo)

        assertEquals(PenPalPairingFailure.UNAVAILABLE_IN_DEMO, store.accept(lin, demo))
        assertNull(store.refuse(lin, blocking = true, demo))
        assertNull(store.withdraw(toWen, demo))
        assertEquals(
            PenPalPairingFailure.UNAVAILABLE_IN_DEMO,
            store.report(PenPalReport("B11300001", PenPalReportReason.OTHER, "", block = true), demo),
        )

        assertEquals(PenPalRequestLists(listOf(gone), emptyList()), state.requests)
        assertEquals(listOf(PenPalBlock("B11300001", "Name B11300001")), demoBlocks.blocks)
        assertEquals(emptyList<String>(), backend.requests)
    }
}
