package org.ntust.app.tigerduck.ui.screen.classtable.sharing

import android.app.Application
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.HeldShareLink
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.auth.session.Account
import org.ntust.app.tigerduck.auth.session.AccountEvent
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.SignOutReason
import org.ntust.app.tigerduck.data.preferences.CredentialManager
import org.ntust.app.tigerduck.data.sharing.ClassTableShareCode
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.penpal.FakePenPalBackend
import org.ntust.app.tigerduck.penpal.ListedPenPal
import org.ntust.app.tigerduck.penpal.PenPalCodeState
import org.ntust.app.tigerduck.penpal.PenPalCodeState.Status
import org.ntust.app.tigerduck.penpal.PenPalRefreshTest.Companion.listed
import org.ntust.app.tigerduck.penpal.PenPalRequestModel
import org.ntust.app.tigerduck.penpal.PenPalRequestModel.Step
import org.ntust.app.tigerduck.penpal.PenPalRequests
import org.ntust.app.tigerduck.penpal.PenPalStudent
import org.ntust.app.tigerduck.ui.screen.announcements.testSessions
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.PenPalAnswer
import org.ntust.app.tigerduck.util.bare
import org.ntust.app.tigerduck.util.set
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant

/**
 * The pairing code a scan or a link read, which the import hands to the request held beside it:
 * its dialogs stand over the class table once the scanner has closed, and a sign-out ends it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ClassTableImportViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val context = RuntimeEnvironment.getApplication()
    private val backend = FakePenPalBackend()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private lateinit var sessions: AccountSessions
    private lateinit var credentials: CredentialManager
    private lateinit var imports: ClassTableImportViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        credentials = CredentialManager(context.getSharedPreferences("credentials-test", 0))
        credentials.ntustStudentId = ACCOUNT
        val auth = bare<AuthService>().also {
            it.set("authState", MutableStateFlow(true))
            it.set("credentials", credentials)
        }
        sessions = testSessions(context)
        sessions.school.signedInFrom(MutableStateFlow(true))
        val requests = PenPalRequests(
            { PenPalRequestModel(backend, blocked = { null }, refresh = {}, scope = scope) },
            scope,
        )
        imports = ClassTableImportViewModel(
            context,
            ImportedClassTableStore({ ImportedClassTableStore.fileIn(context) }, { ACCOUNT }, Dispatchers.Unconfined),
            auth,
            bare(),
            sessions,
            requests,
        )
        dispatcher.scheduler.runCurrent()
    }

    @After
    fun tearDown() {
        imports.viewModelScope.cancel()
        scope.cancel()
        Dispatchers.resetMain()
    }

    private fun looking(status: Status, code: String = CODE, penPal: ListedPenPal? = null) =
        backend.answer("look $code") { PenPalCodeState(status, Instant.EPOCH, OWNER, penPal) }

    /** The request the link to [code] opened, past the store's first read, at its confirmation. */
    private fun opened(code: String = CODE, link: String = "HTTPS://SHARE.TIGERDUCK.APP/PENPAL/$code"): PenPalRequestModel {
        looking(Status.WAITING, code)
        imports.openLink(link)
        dispatcher.scheduler.runCurrent()
        return imports.pairing.value!!
    }

    /** The request [opened], its invite answered: it waits for the code's owner. */
    private fun waiting(): PenPalRequestModel {
        val request = opened()
        backend.answer("ask $CODE") { PenPalCodeState(Status.ASKED, Instant.EPOCH, null, null) }
        imports.answerPairing(request, PenPalAnswer.Invite)
        assertEquals(Step.Waiting(OWNER), request.step.value)
        return request
    }

    @Test
    fun `a pairing link held until the sign-in starts the request once let go, with no import left open`() {
        val held = HeldShareLink(sessions.school)
        assertNull(held.arrived(LINK, mayOpen = false))

        val request = opened(link = held.release(mayOpen = true)!!)

        assertEquals(Step.Confirm(OWNER), request.step.value)
        assertEquals(1, backend.count("look $CODE"))
        assertNull(imports.session.value)
    }

    @Test
    fun `a link that arrived starts nothing until it is taken and opened, and is handed out once`() {
        looking(Status.WAITING)
        imports.linkArrived(LINK)
        dispatcher.scheduler.runCurrent()
        assertEquals(0, backend.count("look $CODE"))

        val open = imports.takeLink()!!
        assertNull(imports.takeLink())
        dispatcher.scheduler.runCurrent()
        assertEquals("the page on screen still asks", 0, backend.count("look $CODE"))

        open()
        dispatcher.scheduler.runCurrent()
        assertEquals(Step.Confirm(OWNER), imports.pairing.value!!.step.value)
    }

    @Test
    fun `a link whose sign-in ended while the page on screen asked opens nothing`() {
        looking(Status.WAITING)
        imports.linkArrived(LINK)
        val open = imports.takeLink()!!
        credentials.ntustStudentId = "B11300009"

        open()
        dispatcher.scheduler.runCurrent()

        assertNull(imports.pairing.value)
        assertEquals(0, backend.count("look $CODE"))
    }

    @Test
    fun `a pairing code the scanner reads closes the scanner and starts the request`() {
        imports.start()
        val scanner = imports.session.value!!
        looking(Status.WAITING)

        assertTrue(scanner.scanned(LINK))

        assertTrue(scanner.state.value.isFinished)
        assertEquals(Step.Confirm(OWNER), imports.pairing.value?.step?.value)
    }

    @Test
    fun `a code the scanner reads as it closes, or as a link takes its place, starts nothing`() {
        imports.start()
        val closed = imports.session.value!!
        imports.end()
        assertTrue(closed.scanned(LINK))

        imports.start()
        val replaced = imports.session.value!!
        imports.openLink("https://share.tigerduck.app/CLASSTABLE/")
        dispatcher.scheduler.runCurrent()
        assertTrue(replaced.scanned(LINK))

        assertNull(imports.pairing.value)
        assertEquals(0, backend.count("look $CODE"))
    }

    @Test
    fun `the scanner closes once it hands its code over, and a link opened meanwhile goes on`() {
        imports.start()
        val scanner = imports.session.value!!
        looking(Status.WAITING)
        assertTrue(scanner.scanned(LINK))
        imports.openLink(SHARE)

        // The scanner's page hears it is done before the link's import has read the store.
        imports.finished(scanner)
        assertNull(imports.session.value)
        dispatcher.scheduler.runCurrent()

        assertNotNull(imports.session.value?.state?.value?.pending)
        // A finish heard late leaves the link's import open.
        imports.finished(scanner)
        assertNotNull(imports.session.value)
    }

    @Test
    fun `the same pairing code read again, by a link or the scanner, leaves the request waiting as it is`() {
        val request = waiting()

        imports.openLink(LINK)
        dispatcher.scheduler.runCurrent()
        imports.start()
        assertTrue(imports.session.value!!.scanned(LINK.lowercase()))

        assertSame(request, imports.pairing.value)
        assertEquals(Step.Waiting(OWNER), request.step.value)
        assertEquals(1, backend.count("look $CODE"))
        assertEquals(0, backend.count("withdraw $CODE"))
    }

    @Test
    fun `Cancel on the wait takes the request back`() {
        val request = waiting()
        backend.answer("withdraw $CODE") { }

        imports.answerPairing(request, PenPalAnswer.Cancel)

        assertNull(imports.pairing.value)
        assertTrue(request.isIdle)
        assertEquals(1, backend.count("withdraw $CODE"))
    }

    /** Its dialogs are gone then, and the pen pals page opens ([ClassTableImportViewModel.pairingEnded]). */
    @Test
    fun `a request that paired is let go once, with nothing taken back`() {
        val request = waiting()
        looking(Status.PAIRED, penPal = listed())
        runBlocking { request.poll() }
        assertEquals(Step.Paired, request.step.value)

        assertTrue(imports.pairingEnded(request))
        assertNull(imports.pairing.value)
        assertFalse("the step told once", imports.pairingEnded(request))
        assertEquals(0, backend.count("withdraw $CODE"))
    }

    @Test
    fun `a newer code takes the place of the request waiting, which is taken back, and the old dialog's answers do nothing`() {
        val first = waiting()
        backend.answer("withdraw $CODE") { }

        val second = opened(SECOND_CODE)

        assertTrue(first.isIdle)
        assertEquals(1, backend.count("withdraw $CODE"))
        assertSame(second, imports.pairing.value)
        assertEquals(Step.Confirm(OWNER), second.step.value)
        // A Cancel or Go to settings on the old dialog, landing before it is gone.
        assertFalse(imports.answerPairing(first, PenPalAnswer.Cancel))
        assertFalse(imports.answerPairing(first, PenPalAnswer.OpenSyncSettings))
        assertSame(second, imports.pairing.value)
        assertEquals(Step.Confirm(OWNER), second.step.value)
    }

    @Test
    fun `a share link ends the pairing under way`() {
        val request = waiting()
        backend.answer("withdraw $CODE") { }
        imports.openLink(SHARE)
        dispatcher.scheduler.runCurrent()

        assertNull(imports.pairing.value)
        assertTrue(request.isIdle)
        assertEquals(1, backend.count("withdraw $CODE"))
        assertNotNull(imports.session.value?.state?.value?.pending)
    }

    @Test
    fun `a sign-out ends the request, and takes nothing back for the sign-in that ended`() {
        val request = waiting()

        sessions.school.signIns.end()
        sessions.emit(AccountEvent.SignedOut(Account.SCHOOL, SignOutReason.SCHOOL, sessions.school.signIns.current, null))
        dispatcher.scheduler.runCurrent()

        assertNull(imports.pairing.value)
        assertTrue(request.isIdle)
        assertEquals(0, backend.count("withdraw $CODE"))
    }

    private companion object {
        const val ACCOUNT = "B00015999"
        const val CODE = "0123456789ABCDEFGHJKMNPQRS"
        const val LINK = "HTTPS://SHARE.TIGERDUCK.APP/PENPAL/$CODE"
        const val SECOND_CODE = "123456789ABCDEFGHJKMNPQRST"
        val SHARE = ClassTableShareCode.encode(
            "B00015001", Instant.parse("2026-10-14T03:20:00Z"), listOf(ClassTableShareCode.Term("1151", listOf("CS1010001"))),
        )!!
        val OWNER = PenPalStudent("B11300009", "王小明")
    }
}
