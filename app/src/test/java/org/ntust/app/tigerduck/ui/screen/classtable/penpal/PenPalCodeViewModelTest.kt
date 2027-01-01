package org.ntust.app.tigerduck.ui.screen.classtable.penpal

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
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
import org.ntust.app.tigerduck.penpal.PenPalLinkModel
import org.ntust.app.tigerduck.penpal.PenPalPairingFailure
import org.ntust.app.tigerduck.penpal.PenPalStudent
import org.ntust.app.tigerduck.penpal.quietPenPalLink
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.ui.navigation.SyncSettingsTrip
import org.ntust.app.tigerduck.util.JvmContext

/** The student's own code held at the activity: one at a time, ended by its dismissal or a sign-out. */
class PenPalCodeViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val signIn = SignInSeries().current
    private var pairs = true
    private var signedIn = true
    private val school = MutableStateFlow(true)
    private var failure: PenPalPairingFailure? = null
    private val saved = mutableListOf<Triple<String, PenPalStudent?, AppIcon>>()

    // Built once the rule has set the main dispatcher, which its sign-out watch runs on.
    private val viewModel by lazy {
        PenPalCodeViewModel(
            buildPairs = { pairs },
            newModel = { if (signedIn) PenPalLinkModel(signIn, "B11300000", quietPenPalLink(JvmContext()), { false }, { failure }) else null },
            schoolChanges = school,
            launcherIcon = flowOf(AppIcon.NAIHU),
            save = { link, owner, icon -> saved += Triple(link, owner, icon); true },
        )
    }

    @Test
    fun `one code at a time, until the sheet is dismissed`() {
        viewModel.open()
        val model = viewModel.model.value
        assertNotNull(model)
        viewModel.open()
        assertSame(model, viewModel.model.value)

        viewModel.dismiss()
        assertNull(viewModel.model.value)
    }

    @Test
    fun `the picture is saved with the launcher's icon`() = runTest {
        assertEquals(AppIcon.NAIHU, viewModel.icon.value)
        val owner = PenPalStudent("B11300000", "王小華")

        assertTrue(viewModel.savePicture("link", owner))

        assertEquals(listOf(Triple("link", owner, AppIcon.NAIHU)), saved)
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
    }

    @Test
    fun `a sign-out closes the code`() {
        viewModel.open()
        assertNotNull(viewModel.model.value)

        school.value = false

        assertNull(viewModel.model.value)
    }
}
