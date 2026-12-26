package org.ntust.app.tigerduck.ui.screen.classtable.penpal

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.ntust.app.tigerduck.appicon.AppIcon
import org.ntust.app.tigerduck.mail.MainDispatcherRule
import org.ntust.app.tigerduck.penpal.FakePenPalBackend
import org.ntust.app.tigerduck.penpal.IssuedPenPalCode
import org.ntust.app.tigerduck.penpal.ListedPenPal
import org.ntust.app.tigerduck.penpal.PenPalCodeState
import org.ntust.app.tigerduck.penpal.PenPalRefreshTest.Companion.listed
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.MING
import org.ntust.app.tigerduck.penpal.PenPalCodeModel
import org.ntust.app.tigerduck.penpal.PenPalPairingFailure
import org.ntust.app.tigerduck.penpal.PenPalStudent
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.ui.navigation.SyncSettingsTrip
import java.time.Instant

/** The pairing code held at the activity: one at a time, ended by its dismissal or a sign-out. */
class PenPalCodeViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val backend = FakePenPalBackend()
    private val series = SignInSeries()
    private val signIn = series.current
    // Where answers and take-backs run; a test may queue them instead, before the view model is built.
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var pairs = true
    private var signedIn = true
    private val school = MutableStateFlow(true)
    private var failure: PenPalPairingFailure? = null

    // Built once the rule has set the main dispatcher, which its sign-out watch runs on.
    private val viewModel by lazy {
        PenPalCodeViewModel(
            buildPairs = { pairs },
            newModel = {
                if (!signedIn) {
                    null
                } else {
                    PenPalCodeModel(
                        signIn, "B11300000", backend, { failure }, demoAccount = false, refresh = {}, naming = { _, _, _ -> },
                        clock = { NOW }, scope = scope,
                    )
                }
            },
            schoolChanges = school,
            launcherIcon = flowOf(AppIcon.NAIHU),
            scope = scope,
        )
    }

    private suspend fun showing(): PenPalCodeModel {
        viewModel.open()
        val model = viewModel.model.value!!
        backend.answer("issue") { IssuedPenPalCode(CODE_ID, CODE, "HTTPS://SHARE.TIGERDUCK.APP/PENPAL/$CODE", NOW.plusSeconds(600)) }
        backend.answer("owner") { PenPalStudent("B11300000", "王小華") }
        model.poll()
        return model
    }

    @Test
    fun `one code at a time, and the sheet's dismissal takes it back`() = runTest {
        val model = showing()
        viewModel.open()
        assertSame(model, viewModel.model.value)

        backend.answer("take-back $CODE_ID") { }
        viewModel.dismiss()
        assertNull(viewModel.model.value)
        assertEquals(1, backend.count("take-back $CODE_ID"))
        assertEquals(AppIcon.NAIHU, viewModel.icon.value)
    }

    private val trip = SyncSettingsTrip("page", from = "classTable")

    @Test
    fun `back from TigerSync's page the code shows again, once, when this device may pair now`() {
        viewModel.tripStarted(trip)
        assertNull("not over the settings", viewModel.model.value)

        viewModel.tripEnded(cameBack = true)
        val again = viewModel.model.value
        assertNotNull(again)
        assertNull(viewModel.trip.value)

        viewModel.dismiss()
        viewModel.tripEnded(cameBack = true)
        assertNull(viewModel.model.value)
    }

    @Test
    fun `it stays gone with sync still off, or when the student went elsewhere`() {
        failure = PenPalPairingFailure.NEEDS_SYNC
        viewModel.tripStarted(trip)
        viewModel.tripEnded(cameBack = true)
        assertNull(viewModel.model.value)

        failure = null
        viewModel.tripStarted(trip)
        viewModel.tripEnded(cameBack = false)
        assertNull(viewModel.model.value)
    }

    @Test
    fun `a sign-out, a link, or a code opened meanwhile ends the wait`() {
        val _ = viewModel.icon
        viewModel.tripStarted(trip)
        school.value = false
        assertNull("signed out", viewModel.trip.value)

        viewModel.tripStarted(trip)
        // What a link does (ClassTableSheets.closeForLink).
        viewModel.dismiss()
        viewModel.tripEnded(cameBack = true)
        assertNull(viewModel.model.value)

        viewModel.tripStarted(trip)
        viewModel.open()
        assertNull("opened by hand", viewModel.trip.value)
    }

    @Test
    fun `no code opens signed out, or on a build that cannot pair`() {
        signedIn = false
        viewModel.open()
        assertNull(viewModel.model.value)

        signedIn = true
        pairs = false
        assertFalse(viewModel.pairs)
        viewModel.open()
        assertNull(viewModel.model.value)
        assertTrue(backend.requests.isEmpty())
    }

    @Test
    fun `a sign-out ends the code, and nothing of it is read again`() = runTest {
        val model = showing()
        // The sign-out ends the sign-in before it tells anyone: the take-back the close tries
        // never leaves the device (PenPalClient refuses an ended sign-in), as iOS sends none.
        backend.answer("take-back $CODE_ID") { }
        series.end()
        school.value = false

        assertNull(viewModel.model.value)
        model.poll()
        assertEquals(0, backend.count("code $CODE_ID"))
    }

    @Test
    fun `a nickname, Go to settings and a failure no new code helps close the sheet, any other answer leaves it`() =
        runTest {
            val model = showing()
            failure = null
            assertFalse(viewModel.answer(PenPalAnswer.Dismissed(PenPalPairingFailure.CODE_GONE)))
            assertFalse(viewModel.answer(PenPalAnswer.Dismissed(PenPalPairingFailure.OTHER_SYNC_OFF)))
            assertTrue(viewModel.answer(PenPalAnswer.Dismissed(PenPalPairingFailure.LIMIT)))
            assertTrue(viewModel.answer(PenPalAnswer.OpenSyncSettings))
            assertTrue(viewModel.answer(PenPalAnswer.Name("小明")))
            assertFalse("no one asked, so nothing is sent", viewModel.answer(PenPalAnswer.Accept))
            assertNotNull(model.state.value.code)
            assertEquals(0, backend.count("accept $CODE_ID"))
        }

    @Test
    fun `an accept starts at once, so a close right after it waits for it rather than refusing the request`() = runTest {
        // Answers and take-backs wait in a queue until the test runs it.
        scope = CoroutineScope(StandardTestDispatcher(testScheduler))
        val model = showing()
        backend.answer("code $CODE_ID") {
            PenPalCodeState(PenPalCodeState.Status.ASKED, NOW.plusSeconds(600), PenPalStudent("B11300009", "王小明"), null)
        }
        model.poll()
        val accepted = CompletableDeferred<ListedPenPal>()
        backend.answer("accept $CODE_ID") { accepted.await() }

        assertFalse(viewModel.answer(PenPalAnswer.Accept))
        assertTrue(model.state.value.isAnswering)
        // As a link closes the sheet.
        viewModel.dismiss()
        testScheduler.runCurrent()
        assertEquals(0, backend.count("take-back $CODE_ID"))

        accepted.complete(listed())
        testScheduler.advanceUntilIdle()
        assertEquals("a code that paired is not taken back", 0, backend.count("take-back $CODE_ID"))
        assertEquals(MING, model.state.value.paired?.id)
    }

    private companion object {
        val NOW: Instant = Instant.ofEpochSecond(1_796_780_700)
        const val CODE_ID = "5f0c6a8e-1b2d-4c3e-8f9a-0b1c2d3e4f50"
        const val CODE = "0123456789ABCDEFGHJKMNPQRS"
    }
}
