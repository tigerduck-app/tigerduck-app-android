package org.ntust.app.tigerduck.ui.screen.classtable.penpal

import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.ntust.app.tigerduck.auth.NotSignedInException
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.mail.MainDispatcherRule
import org.ntust.app.tigerduck.network.backend.BackendError
import org.ntust.app.tigerduck.network.backend.BackendException
import org.ntust.app.tigerduck.penpal.FakePenPalBackend
import org.ntust.app.tigerduck.penpal.ListedPenPal
import org.ntust.app.tigerduck.penpal.PenPalAllows
import org.ntust.app.tigerduck.penpal.PenPalChanges
import org.ntust.app.tigerduck.penpal.PenPalRefusal
import org.ntust.app.tigerduck.penpal.PenPalRefusedException
import org.ntust.app.tigerduck.penpal.PenPalShared
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.MING
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.penPal
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.PenPalSwitchesViewModel.Failure
import org.ntust.app.tigerduck.util.JvmContext
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.Instant

/**
 * A pen pal's page, as iOS's PenPalSwitchesModel: one change at a time, shown while it is sent, and
 * one that did not go through told as the network's only when the backend was never reached.
 */
class PenPalSwitchesViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val context: Context = JvmContext()
    private val file get() = File(context.noBackupFilesDir, "imported_class_tables.json")
    private val list = ImportedClassTableStore({ file }, { "B11300000" }, Dispatchers.Unconfined)
    private val backend = FakePenPalBackend()
    private val changes = PenPalChanges(backend, covers = { it.isDemo }, store = list, readListAgain = {})
    private val signIn = SignInSeries().current
    private val stored = penPal(MING).penPal!!.iAllow

    /** Whether the device has a network, as NetworkChecker says when a change fails. */
    private var network = true

    private val viewModel by lazy {
        PenPalSwitchesViewModel(MING, list, changes, { signIn }, { network }, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
    }

    private fun holding(vararg people: ImportedPerson) = runBlocking { list.update(signIn) { people.toList() } }

    private fun answered(iAllow: PenPalAllows) = ListedPenPal(
        MING, "B11300009", "王小明", Instant.EPOCH, iAllow, iAllow, paused = false, pausedBy = null, versions = null,
    )

    /** The backend's answer [status] with [code], as the client throws one it names no pen pal refusal for. */
    private fun refused(status: Int, code: String?) = BackendException(BackendError(status, code), "pen pal request failed: HTTP $status")

    @Test
    fun `a switch shows its new value while it is sent, and nothing else can change meanwhile`() {
        holding(penPal(MING))
        val answer = CompletableDeferred<ListedPenPal>()
        backend.answer("allow $MING") { answer.await() }

        viewModel.set(PenPalShared.CLUBS, true)

        assertEquals(stored.with(PenPalShared.CLUBS, true), viewModel.shownAllows.value)
        assertTrue(viewModel.isBusy.value)
        assertNull("one change at a time", viewModel.set(PenPalShared.ASSIGNMENTS, true))
        assertNull(viewModel.end())

        val held = stored.with(PenPalShared.CLUBS, true)
        answer.complete(answered(held))

        assertFalse(viewModel.isBusy.value)
        assertEquals(held, viewModel.shownAllows.value)
        assertEquals(held, viewModel.person.value?.penPal?.iAllow)
        assertNull(viewModel.failure.value)
    }

    @Test
    fun `a switch that never reached the backend says the network failed and shows the stored value again`() {
        holding(penPal(MING))
        backend.answer("allow $MING") { throw UnknownHostException("Unable to resolve host") }

        viewModel.set(PenPalShared.ASSIGNMENTS, true)

        assertEquals(Failure.OFFLINE, viewModel.failure.value)
        assertFalse(viewModel.isBusy.value)
        assertEquals(stored, viewModel.shownAllows.value)

        viewModel.dismissFailed()
        assertNull(viewModel.failure.value)
    }

    @Test
    fun `an end that never reached the backend says the network failed, and the page stays`() {
        holding(penPal(MING))
        backend.answer("end $MING") { throw SocketTimeoutException("timeout") }

        viewModel.end()

        assertEquals(Failure.OFFLINE, viewModel.failure.value)
        assertFalse(viewModel.isBusy.value)
        assertFalse(viewModel.gone.value)
    }

    /** tigerduck-app#1230: an expired session, or any other answer, is no network failure. */
    @Test
    fun `a switch the backend refused says the change failed, not the network`() {
        holding(penPal(MING))
        listOf(refused(400, "bad_request"), refused(401, "session_revoked"), refused(503, null)).forEach { refusal ->
            backend.answer("allow $MING") { throw refusal }

            viewModel.set(PenPalShared.CLUBS, true)

            assertEquals("${refusal.message}", Failure.CHANGE, viewModel.failure.value)
            assertEquals(stored, viewModel.shownAllows.value)
            viewModel.dismissFailed()
        }
    }

    @Test
    fun `an end the backend refused says the removal failed, and the pen pal stays`() {
        holding(penPal(MING))
        listOf(refused(400, "bad_request"), PenPalRefusedException(PenPalRefusal.NOT_ALLOWED, 403)).forEach { refusal ->
            backend.answer("end $MING") { throw refusal }

            viewModel.end()

            assertEquals("${refusal.message}", Failure.END, viewModel.failure.value)
            assertFalse(viewModel.gone.value)
            assertEquals(MING, viewModel.person.value?.id)
            viewModel.dismissFailed()
        }
    }

    @Test
    fun `a switch or an end the list could not keep says the change failed, not the network`() {
        holding(penPal(MING))
        backend.answer("allow $MING") { throw IOException("pen pals: the class table list could not be saved") }
        viewModel.set(PenPalShared.CLUBS, true)
        assertEquals(Failure.CHANGE, viewModel.failure.value)

        viewModel.dismissFailed()
        backend.answer("end $MING") { throw IOException("pen pals: the class table list could not be saved") }
        viewModel.end()
        assertEquals(Failure.END, viewModel.failure.value)
    }

    /**
     * A token in its last seconds is renewed before the request; with no network the renewal and the
     * sign-in after it get no answer, and the request goes with no session (NotSignedInException).
     */
    @Test
    fun `a switch or an end left with no session for want of a network says the network failed`() {
        holding(penPal(MING))
        network = false
        backend.answer("allow $MING") { throw NotSignedInException() }
        viewModel.set(PenPalShared.CLUBS, true)
        assertEquals(Failure.OFFLINE, viewModel.failure.value)
        assertEquals(stored, viewModel.shownAllows.value)

        viewModel.dismissFailed()
        backend.answer("end $MING") { throw NotSignedInException() }
        viewModel.end()
        assertEquals(Failure.OFFLINE, viewModel.failure.value)
        assertFalse(viewModel.gone.value)
    }

    @Test
    fun `no session with the network up, or an answer with it gone since, says what failed`() {
        holding(penPal(MING))
        backend.answer("allow $MING") { throw NotSignedInException() }
        viewModel.set(PenPalShared.CLUBS, true)
        assertEquals(Failure.CHANGE, viewModel.failure.value)

        viewModel.dismissFailed()
        backend.answer("end $MING") { throw NotSignedInException() }
        viewModel.end()
        assertEquals(Failure.END, viewModel.failure.value)

        viewModel.dismissFailed()
        network = false
        backend.answer("allow $MING") { throw refused(400, "bad_request") }
        viewModel.set(PenPalShared.CLUBS, true)
        assertEquals(Failure.CHANGE, viewModel.failure.value)
    }

    @Test
    fun `the page goes once the pen pal is gone, ended here or anywhere else`() {
        holding(penPal(MING))
        assertFalse(viewModel.gone.value)
        backend.answer("end $MING") { }

        viewModel.end()

        assertNull(viewModel.person.value)
        assertTrue(viewModel.gone.value)
        assertNull(viewModel.failure.value)
    }

    @Test
    fun `a page opened on a pen pal the list no longer holds goes once the list is read`() {
        holding()

        assertNull(viewModel.shownAllows.value)
        assertTrue(viewModel.gone.value)
    }
}
