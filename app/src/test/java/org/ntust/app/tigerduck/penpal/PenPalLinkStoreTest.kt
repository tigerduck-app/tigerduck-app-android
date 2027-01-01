package org.ntust.app.tigerduck.penpal

import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.JvmContext
import java.io.IOException

/** The student's own pairing link, kept and reset ([PenPalLinkStore]) and as a page shows it ([PenPalLinkModel]). */
class PenPalLinkStoreTest {

    private val prefs = JvmContext().getSharedPreferences("pen_pal_link", Context.MODE_PRIVATE)
    private val backend = FakePenPalBackend()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val series = SignInSeries()
    private val signIn = series.current
    private var blocked: PenPalPairingFailure? = null

    private fun started() = PenPalLinkStore(prefs, backend, scope)
    private val store = started()
    private fun model(demo: Boolean = false) =
        PenPalLinkModel(if (demo) SignInSeries(demo = true).current else signIn, "B11300000", store, { it.isDemo }, { blocked })

    private val me = PenPalStudent("B11300000", "王小華", 12)
    private val first = OwnPenPalLink("HTTPS://SHARE.TIGERDUCK.APP/PENPAL/0123456789ABCDEFGHJKMNPQRS", me)
    private val second = OwnPenPalLink("HTTPS://SHARE.TIGERDUCK.APP/PENPAL/123456789ABCDEFGHJKMNPQRST", me)

    private fun offline(request: String) = backend.answer(request) { throw IOException("offline") }

    @Test
    fun `the link read is there at the next start with its student, and gone after a sign-out`() = runBlocking {
        backend.answer("link") { first }

        assertNull(store.read(signIn))

        assertEquals(first, store.own.value)
        assertEquals(first, started().own.value)
        store.forgetAccount()
        assertNull(store.own.value)
        assertNull(started().own.value)
    }

    @Test
    fun `a stored link of another form is read again rather than trusted`() {
        for (kept in listOf("", "[]", "{", """{"link": "L"}""")) {
            prefs.edit().putString("link", kept).apply()
            assertNull(kept, started().own.value)
        }
    }

    @Test
    fun `a reset puts the new link in the old one's place, and a second tap shares its answer`() = runBlocking {
        backend.answer("link") { first }
        store.read(signIn)
        val late = CompletableDeferred<OwnPenPalLink>()
        backend.answer("reset-link") { late.await() }

        val answers = List(2) { async(Dispatchers.Unconfined) { store.reset(signIn) } }
        late.complete(second)

        answers.forEach { assertNull(it.await()) }
        assertEquals(1, backend.count("reset-link"))
        assertEquals(second, started().own.value)
    }

    @Test
    fun `a reset that failed keeps the link there was and says why`() = runBlocking {
        backend.answer("link") { first }
        store.read(signIn)
        offline("reset-link")

        assertEquals(PenPalPairingFailure.UNREACHABLE, store.reset(signIn))
        assertEquals(first, store.own.value)
    }

    /** It may be the old link, which pairs with no one any more. */
    @Test
    fun `a link read before a reset began is dropped, and read again after it`() = runBlocking {
        val old = CompletableDeferred<OwnPenPalLink>()
        backend.answer("link") { old.await() }
        val reading = launch(Dispatchers.Unconfined) { assertNull(store.read(signIn)) }
        backend.answer("reset-link") { second }
        store.reset(signIn)
        backend.answer("link") { second }

        old.complete(first)
        reading.join()

        assertEquals(second, store.own.value)
        assertEquals(2, backend.count("link"))
    }

    @Test
    fun `a link read during a second reset is dropped too, the first one waited for`() = runBlocking {
        val resets = List(2) { CompletableDeferred<OwnPenPalLink>() }
        resets.forEach { backend.answer("reset-link") { it.await() } }
        val old = CompletableDeferred<OwnPenPalLink>()
        backend.answer("link") { old.await() }
        backend.answer("link") { second }
        val firstReset = launch(Dispatchers.Unconfined) { store.reset(signIn) }
        val reading = launch { assertNull(store.read(signIn)) }
        yield()

        // The read goes on only at the next yield, when another reset is under way.
        resets[0].complete(first)
        val secondReset = launch(Dispatchers.Unconfined) { store.reset(signIn) }
        while (backend.count("link") == 0) yield()
        resets[1].complete(second)
        secondReset.join()
        old.complete(first)
        reading.join()
        firstReset.join()

        assertEquals(second, store.own.value)
        assertEquals(2, backend.count("link"))
    }

    @Test
    fun `a page shows the last link at once, and goes on showing it with no connection`() = runBlocking {
        backend.answer("link") { first }
        val page = model()
        assertEquals("the owner is known before the link is", PenPalLinkModel.State(owner = PenPalStudent("B11300000", null)), page.state.value)
        page.load()
        assertEquals(PenPalLinkModel.State(first.link, me), page.state.value)

        val again = model()
        assertEquals(first.link, again.state.value.link)
        offline("link")
        again.load()
        assertEquals(PenPalLinkModel.State(first.link, me), again.state.value)
    }

    @Test
    fun `a page opened during a reset shows the new link, with the read after it failed too`() = runBlocking {
        backend.answer("link") { first }
        store.read(signIn)
        val late = CompletableDeferred<OwnPenPalLink>()
        backend.answer("reset-link") { late.await() }
        val reset = launch(Dispatchers.Unconfined) { store.reset(signIn) }
        offline("link")
        val page = model()
        val reading = launch(Dispatchers.Unconfined) { page.load() }

        late.complete(second)
        reset.join()
        reading.join()

        assertEquals(PenPalLinkModel.State(second.link, me), page.state.value)
    }

    @Test
    fun `with no link kept a failed read says why, and the next one that lands shows the link`() = runBlocking {
        offline("link")
        val page = model()
        page.load()
        assertEquals(PenPalPairingFailure.UNREACHABLE, page.state.value.failure)
        assertNull(page.state.value.link)

        backend.answer("link") { first }
        page.load()
        assertEquals(PenPalLinkModel.State(first.link, me), page.state.value)
    }

    @Test
    fun `a device that cannot pair shows no link, kept or not, and asks for none`() = runBlocking {
        backend.answer("link") { first }
        store.read(signIn)
        blocked = PenPalPairingFailure.NEEDS_SYNC

        val page = model()
        assertNull(page.state.value.link)
        page.load()

        assertEquals(PenPalPairingFailure.NEEDS_SYNC, page.state.value.failure)
        assertEquals(PenPalPairingFailure.NEEDS_SYNC, page.reset())
        assertFalse(page.mayPairNow)
        assertEquals(1, backend.requests.size)
    }

    @Test
    fun `a suspended student is told so over a link kept`() = runBlocking {
        backend.answer("link") { first }
        store.read(signIn)
        backend.answer("link") { throw PenPalRefusedException(PenPalRefusal.SUSPENDED, 403) }

        val page = model()
        page.load()

        assertEquals(PenPalPairingFailure.SUSPENDED, page.state.value.failure)
        assertNull(page.state.value.link)
    }

    @Test
    fun `an answer after the sign-out is kept nowhere`() = runBlocking {
        val late = CompletableDeferred<OwnPenPalLink>()
        backend.answer("link") { late.await() }
        val page = model()
        val reading = launch(Dispatchers.Unconfined) { page.load() }

        series.end()
        store.forgetAccount()
        late.complete(first)
        reading.join()

        assertNull(store.own.value)
        assertNull(page.state.value.link)
        assertNull(started().own.value)
    }

    @Test
    fun `the demo shows its link and cannot put another in its place`() = runBlocking {
        val page = model(demo = true)
        page.load()

        assertEquals(PenPalLink.DEMO, page.state.value.link)
        assertEquals(PenPalPairingFailure.UNAVAILABLE_IN_DEMO, page.reset())
        assertTrue(backend.requests.isEmpty())
        assertNull("a link no backend gave is not kept", started().own.value)
    }

    @Test
    fun `a state's line in a log names no link`() {
        assertFalse(PenPalLinkModel.State(first.link, me).toString().contains(first.link))
    }
}
