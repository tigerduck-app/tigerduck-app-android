package org.ntust.app.tigerduck.ui.screen.classtable.sharing

import android.app.Application
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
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
import org.ntust.app.tigerduck.penpal.PenPalCodeState
import org.ntust.app.tigerduck.penpal.PenPalCodeState.Status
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
    private lateinit var imports: ClassTableImportViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        val credentials = CredentialManager(context.getSharedPreferences("credentials-test", 0))
        credentials.ntustStudentId = ACCOUNT
        val auth = bare<AuthService>().also {
            it.set("authState", MutableStateFlow(true))
            it.set("credentials", credentials)
        }
        sessions = testSessions(context)
        sessions.school.signedInFrom(MutableStateFlow(true))
        val requests = PenPalRequests(
            { PenPalRequestModel(backend, blocked = { null }, refresh = {}, naming = { _, _, _ -> }, scope = scope) },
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

    private fun looking(status: Status) =
        backend.answer("look $CODE") { PenPalCodeState(status, Instant.EPOCH, OWNER, null) }

    /** The request [link] opened, past the store's first read, at its confirmation. */
    private fun opened(link: String = LINK): PenPalRequestModel {
        looking(Status.WAITING)
        imports.openLink(link)
        dispatcher.scheduler.runCurrent()
        return imports.pairing.value!!
    }

    /** The request [opened], its invite answered: it waits for the code's owner. */
    private fun waiting(): PenPalRequestModel {
        val request = opened()
        backend.answer("ask $CODE") { PenPalCodeState(Status.ASKED, Instant.EPOCH, null, null) }
        imports.answerPairing(PenPalAnswer.Invite)
        assertEquals(Step.Waiting(OWNER), request.step.value)
        return request
    }

    @Test
    fun `a pairing link held until the sign-in starts the request once let go, with no import left open`() {
        val held = HeldShareLink(sessions.school)
        assertNull(held.arrived(LINK, mayOpen = false))

        val request = opened(held.release(mayOpen = true)!!)

        assertEquals(Step.Confirm(OWNER), request.step.value)
        assertEquals(1, backend.count("look $CODE"))
        assertNull(imports.session.value)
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
    fun `Cancel on the wait takes the request back, and Done on the nickname ends the dialogs`() {
        val request = waiting()
        backend.answer("withdraw $CODE") { }

        imports.answerPairing(PenPalAnswer.Cancel)

        assertNull(imports.pairing.value)
        assertTrue(request.isIdle)
        assertEquals(1, backend.count("withdraw $CODE"))

        opened()
        imports.answerPairing(PenPalAnswer.Name(""))
        assertNull(imports.pairing.value)
    }

    @Test
    fun `a newer code takes the place of the request waiting, which is taken back`() {
        val first = waiting()
        backend.answer("withdraw $CODE") { }

        val second = opened()

        assertTrue(first.isIdle)
        assertEquals(1, backend.count("withdraw $CODE"))
        assertSame(second, imports.pairing.value)
        assertEquals(Step.Confirm(OWNER), second.step.value)
    }

    @Test
    fun `a share link ends the pairing under way`() {
        val request = waiting()
        backend.answer("withdraw $CODE") { }
        val share = ClassTableShareCode.encode(
            "B00015001", Instant.parse("2026-10-14T03:20:00Z"), listOf(ClassTableShareCode.Term("1151", listOf("CS1010001"))),
        )!!

        imports.openLink(share)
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
        val OWNER = PenPalStudent("B11300009", "王小明")
    }
}
