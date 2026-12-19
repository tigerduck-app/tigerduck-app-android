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
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.mail.MainDispatcherRule
import org.ntust.app.tigerduck.penpal.FakePenPalBackend
import org.ntust.app.tigerduck.penpal.ListedPenPal
import org.ntust.app.tigerduck.penpal.PenPalAllows
import org.ntust.app.tigerduck.penpal.PenPalChanges
import org.ntust.app.tigerduck.penpal.PenPalShared
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.MING
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.penPal
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.JvmContext
import java.io.File
import java.io.IOException
import java.time.Instant

/** A pen pal's page, as iOS's PenPalSwitchesModel: one change at a time, shown while it is sent. */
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

    private val viewModel by lazy {
        PenPalSwitchesViewModel(MING, list, changes, { signIn }, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
    }

    private fun holding(vararg people: ImportedPerson) = runBlocking { list.update(signIn) { people.toList() } }

    private fun answered(iAllow: PenPalAllows) = ListedPenPal(
        MING, "B11300009", "王小明", Instant.EPOCH, iAllow, iAllow, paused = false, pausedBy = null, versions = null,
    )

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
        assertFalse(viewModel.failed.value)
    }

    @Test
    fun `a switch not sent says it failed and shows the stored value again`() {
        holding(penPal(MING))
        backend.answer("allow $MING") { throw IOException("offline") }

        viewModel.set(PenPalShared.ASSIGNMENTS, true)

        assertTrue(viewModel.failed.value)
        assertFalse(viewModel.isBusy.value)
        assertEquals(stored, viewModel.shownAllows.value)

        viewModel.dismissFailed()
        assertFalse(viewModel.failed.value)
    }

    @Test
    fun `an end not sent says it failed, and the page stays`() {
        holding(penPal(MING))
        backend.answer("end $MING") { throw IOException("offline") }

        viewModel.end()

        assertTrue(viewModel.failed.value)
        assertFalse(viewModel.isBusy.value)
        assertFalse(viewModel.gone.value)
    }

    @Test
    fun `the page goes once the pen pal is gone, ended here or anywhere else`() {
        holding(penPal(MING))
        assertFalse(viewModel.gone.value)
        backend.answer("end $MING") { }

        viewModel.end()

        assertNull(viewModel.person.value)
        assertTrue(viewModel.gone.value)
        assertFalse(viewModel.failed.value)
    }

    @Test
    fun `a page opened on a pen pal the list no longer holds goes once the list is read`() {
        holding()

        assertNull(viewModel.shownAllows.value)
        assertTrue(viewModel.gone.value)
    }
}
