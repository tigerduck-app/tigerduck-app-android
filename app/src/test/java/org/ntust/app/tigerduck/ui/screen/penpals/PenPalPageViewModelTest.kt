package org.ntust.app.tigerduck.ui.screen.penpals

import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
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
import org.ntust.app.tigerduck.penpal.PenPalAssignment
import org.ntust.app.tigerduck.penpal.PenPalChanges
import org.ntust.app.tigerduck.penpal.PenPalRefresh
import org.ntust.app.tigerduck.penpal.PenPalRefusal
import org.ntust.app.tigerduck.penpal.PenPalRefusedException
import org.ntust.app.tigerduck.penpal.PenPalSwitch
import org.ntust.app.tigerduck.penpal.PenPalVersions
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.MING
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.penPal
import org.ntust.app.tigerduck.penpal.quietListEdits
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.JvmContext
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.Instant

/**
 * A pen pal's page, as iOS's PenPalPage: one change at a time, shown while it is sent, and
 * one that did not go through told as the network's only when the backend was never reached.
 */
class PenPalPageViewModelTest {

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

    private val assignments = MutableStateFlow<Map<String, PenPalRefresh.HeldAssignments>>(emptyMap())

    private val viewModel by lazy {
        PenPalPageViewModel(
            MING, list, changes, quietListEdits(list), assignments, { signIn }, { network },
            CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )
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

        viewModel.set(PenPalSwitch.CLUBS, true)

        assertEquals(stored.with(PenPalSwitch.CLUBS, true), viewModel.shownAllows.value)
        assertTrue(viewModel.isBusy.value)
        assertNull("one change at a time", viewModel.set(PenPalSwitch.ASSIGNMENTS, true))
        assertNull(viewModel.end(blocking = false))

        val held = stored.with(PenPalSwitch.CLUBS, true)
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

        viewModel.set(PenPalSwitch.ASSIGNMENTS, true)

        assertEquals(PenPalChangeFailure.OFFLINE, viewModel.failure.value)
        assertFalse(viewModel.isBusy.value)
        assertEquals(stored, viewModel.shownAllows.value)

        viewModel.dismissFailed()
        assertNull(viewModel.failure.value)
    }

    @Test
    fun `an end that never reached the backend says the network failed, and the page stays`() {
        holding(penPal(MING))
        backend.answer("end $MING") { throw SocketTimeoutException("timeout") }

        viewModel.end(blocking = false)

        assertEquals(PenPalChangeFailure.OFFLINE, viewModel.failure.value)
        assertFalse(viewModel.isBusy.value)
        assertFalse(viewModel.gone.value)
    }

    /** tigerduck-app#1230: an expired session, or any other answer, is no network failure. */
    @Test
    fun `a switch the backend refused says the change failed, not the network`() {
        holding(penPal(MING))
        listOf(refused(400, "bad_request"), refused(401, "session_revoked"), refused(503, null)).forEach { refusal ->
            backend.answer("allow $MING") { throw refusal }

            viewModel.set(PenPalSwitch.CLUBS, true)

            assertEquals("${refusal.message}", PenPalChangeFailure.CHANGE, viewModel.failure.value)
            assertEquals(stored, viewModel.shownAllows.value)
            viewModel.dismissFailed()
        }
    }

    @Test
    fun `an end the backend refused says the removal failed, and the pen pal stays`() {
        holding(penPal(MING))
        listOf(refused(400, "bad_request"), PenPalRefusedException(PenPalRefusal.NOT_ALLOWED, 403)).forEach { refusal ->
            backend.answer("end $MING") { throw refusal }

            viewModel.end(blocking = false)

            assertEquals("${refusal.message}", PenPalChangeFailure.END, viewModel.failure.value)
            assertFalse(viewModel.gone.value)
            assertEquals(MING, viewModel.person.value?.id)
            viewModel.dismissFailed()
        }
    }

    @Test
    fun `a switch or an end the list could not keep says the change failed, not the network`() {
        holding(penPal(MING))
        backend.answer("allow $MING") { throw IOException("pen pals: the class table list could not be saved") }
        viewModel.set(PenPalSwitch.CLUBS, true)
        assertEquals(PenPalChangeFailure.CHANGE, viewModel.failure.value)

        viewModel.dismissFailed()
        backend.answer("end $MING") { throw IOException("pen pals: the class table list could not be saved") }
        viewModel.end(blocking = false)
        assertEquals(PenPalChangeFailure.END, viewModel.failure.value)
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
        viewModel.set(PenPalSwitch.CLUBS, true)
        assertEquals(PenPalChangeFailure.OFFLINE, viewModel.failure.value)
        assertEquals(stored, viewModel.shownAllows.value)

        viewModel.dismissFailed()
        backend.answer("end $MING") { throw NotSignedInException() }
        viewModel.end(blocking = false)
        assertEquals(PenPalChangeFailure.OFFLINE, viewModel.failure.value)
        assertFalse(viewModel.gone.value)
    }

    @Test
    fun `no session with the network up, or an answer with it gone since, says what failed`() {
        holding(penPal(MING))
        backend.answer("allow $MING") { throw NotSignedInException() }
        viewModel.set(PenPalSwitch.CLUBS, true)
        assertEquals(PenPalChangeFailure.CHANGE, viewModel.failure.value)

        viewModel.dismissFailed()
        backend.answer("end $MING") { throw NotSignedInException() }
        viewModel.end(blocking = false)
        assertEquals(PenPalChangeFailure.END, viewModel.failure.value)

        viewModel.dismissFailed()
        network = false
        backend.answer("allow $MING") { throw refused(400, "bad_request") }
        viewModel.set(PenPalSwitch.CLUBS, true)
        assertEquals(PenPalChangeFailure.CHANGE, viewModel.failure.value)
    }

    @Test
    fun `the page goes once the pen pal is gone, ended here or anywhere else`() {
        holding(penPal(MING))
        assertFalse(viewModel.gone.value)
        backend.answer("end $MING") { }

        viewModel.end(blocking = false)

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

    /** What they share is read while the pairing is not paused and their switches allow it. */
    private fun sharing(allows: PenPalAllows, paused: Boolean = false) = penPal(MING).let {
        it.copy(penPal = it.penPal!!.copy(allowsMe = allows, paused = paused, listed = PenPalVersions("a", "b", "c")))
    }

    private val all = PenPalAllows(latestClassTable = true, pastClassTables = true, clubs = true, assignments = true)

    private fun homework(id: Long, done: Boolean = false) =
        PenPalAssignment(id, "1151", "CS1010001", "HW $id", Instant.ofEpochSecond(1_796_000_000 - id), null, "", done)

    @Test
    fun `the class table and the unfinished assignments show while they may be read, by due date`() {
        holding(sharing(all))
        assertTrue(viewModel.showsClassTable.value)
        assertNull("none read yet", viewModel.assignments.value)

        assignments.value = mapOf(MING to PenPalRefresh.HeldAssignments("c", listOf(homework(1), homework(2), homework(3, done = true))))

        val shown = viewModel.assignments.value!!
        assertEquals(listOf("HW 2", "HW 1"), shown.listed.map { it.title })
        assertEquals(listOf(2L, 1L), shown.listed.map { shown.opened(it)?.id })
        assertEquals(1L, shown.find(1, "1151", "CS1010001")?.id)
        assertNull("a finished one's page closes", shown.find(3, "1151", "CS1010001"))

        for (hidden in listOf(sharing(all.copy(latestClassTable = false, pastClassTables = false)), sharing(all, paused = true))) {
            holding(hidden)
            assertFalse(viewModel.showsClassTable.value)
            assertNull(viewModel.assignments.value)
        }
    }

    @Test
    fun `a new nickname is kept in the list, and a blank one leaves it`() {
        holding(penPal(MING, nickname = "阿明"))

        viewModel.rename("  小明 ")
        assertEquals("小明", viewModel.person.value?.nickname)

        viewModel.rename(" ")
        assertEquals("小明", viewModel.person.value?.nickname)
        assertNull(viewModel.failure.value)
    }

    @Test
    fun `an end that blocks sends the block too`() {
        holding(penPal(MING))
        backend.answer("end $MING blocking") { }
        backend.answer("refuse B11300009 blocking") { }

        viewModel.end(blocking = true)

        assertTrue(viewModel.gone.value)
        assertEquals(listOf("end $MING blocking", "refuse B11300009 blocking"), backend.requests)
    }
}
