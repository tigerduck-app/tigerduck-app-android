package org.ntust.app.tigerduck.ui.screen.penpals

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.penpal.DemoPenPalBlocks
import org.ntust.app.tigerduck.penpal.FakePenPalBackend
import org.ntust.app.tigerduck.penpal.PenPalPairingFailure
import org.ntust.app.tigerduck.penpal.PenPalRefreshTest.Companion.listed
import org.ntust.app.tigerduck.penpal.PenPalRefusal
import org.ntust.app.tigerduck.penpal.PenPalRefusedException
import org.ntust.app.tigerduck.penpal.PenPalRequestLists
import org.ntust.app.tigerduck.penpal.PenPalRequestStore
import org.ntust.app.tigerduck.penpal.PenPalStudent
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.ui.component.SpokenDates
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException
import java.time.Instant

/** The requests page, as iOS's PenPalRequestsView: what each row offers and sends. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h1200dp")
class PenPalRequestsScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val backend = FakePenPalBackend()
    private val signedIn = MutableStateFlow(true)
    private var blocked: PenPalPairingFailure? = null
    private val store = PenPalRequestStore(
        RuntimeEnvironment.getApplication().getSharedPreferences("pen_pal_requests", 0), backend, DemoPenPalBlocks(),
        { false }, { blocked }, {},
    )
    private val done = mutableListOf<String>()

    private fun string(id: Int) = composeRule.activity.getString(id)

    private val lin = PenPalRequestLists.Received("lin", PenPalStudent("B11300001", "林小美"), Instant.EPOCH, withdrawn = false)
    private val gone = PenPalRequestLists.Received("gone", PenPalStudent("B11300002", null), Instant.EPOCH, withdrawn = true)
    private val wen = PenPalRequestLists.Sent(PenPalStudent("B11300003", null), Instant.EPOCH)
    private val none = PenPalRequestLists(emptyList(), emptyList())

    private fun showPage(vararg reads: PenPalRequestLists) {
        reads.forEach { read -> backend.answer("requests") { read } }
        val viewModel = PenPalRequestsViewModel(store, signedIn, SignInSeries().current, scope)
        composeRule.setContent {
            MaterialTheme { PenPalRequestsScreen({ done += "back" }, { id, name -> done += "report $id $name" }, viewModel, noPictures()) }
        }
        composeRule.waitForIdle()
    }

    private fun tap(id: Int) {
        composeRule.onNodeWithText(string(id)).performClick()
        composeRule.waitForIdle()
    }

    private fun tapMenu(id: Int) {
        composeRule.onNodeWithContentDescription(string(R.string.action_more_actions)).performClick()
        composeRule.waitForIdle()
        tap(id)
    }

    private fun answers() = backend.requests.filter { it != "requests" }

    @Test
    fun `a received request names who asks, and Accept accepts it`() {
        backend.answer("accept lin") { listed() }
        showPage(PenPalRequestLists(listOf(lin), emptyList()), none)

        composeRule.onNodeWithText(string(R.string.pen_pal_requests_received)).assertExists()
        composeRule.onNodeWithText("林小美").assertExists()
        composeRule.onNodeWithText("B11300001", substring = true).assertExists()
        // Its date in words, not as drawn.
        val spoken = SpokenDates.listDate(lin.receivedAt, AppClock.instant(), composeRule.activity.resources.configuration.locales[0])
        composeRule.onNodeWithText("B11300001 · $spoken").assertExists()
        tap(R.string.pen_pal_accept)

        assertEquals(listOf("accept lin"), answers())
        composeRule.onNodeWithText(string(R.string.pen_pal_requests_empty)).assertExists()
    }

    @Test
    fun `Refuse refuses, and the menu reports or blocks too`() {
        backend.answer("refuse B11300001") { throw IOException("offline") }
        backend.answer("refuse B11300001 blocking") { }
        showPage(PenPalRequestLists(listOf(lin), emptyList()), none)

        tap(R.string.pen_pal_refuse)
        composeRule.onNodeWithText(string(R.string.error_network_unavailable)).assertExists()
        tap(R.string.action_got_it)
        tapMenu(R.string.pen_pal_report)
        tapMenu(R.string.pen_pal_refuse_and_block)

        assertEquals(listOf("report B11300001 林小美"), done)
        assertEquals(listOf("refuse B11300001", "refuse B11300001 blocking"), answers())
    }

    @Test
    fun `a withdrawn request offers no answer, only to be cleared, reported or its sender blocked`() {
        backend.answer("refuse B11300002") { }
        showPage(PenPalRequestLists(listOf(gone), emptyList()), none)

        composeRule.onNodeWithText(string(R.string.pen_pal_accept)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.pen_pal_request_withdrawn)).assertExists()
        tapMenu(R.string.pen_pal_request_clear)

        assertEquals(listOf("refuse B11300002"), answers())
    }

    @Test
    fun `a sent request is withdrawn, its button waiting meanwhile`() {
        val late = CompletableDeferred<Unit>()
        backend.answer("withdraw-request B11300003") { late.await() }
        showPage(PenPalRequestLists(emptyList(), listOf(wen)), none)

        tap(R.string.pen_pal_request_withdraw)
        composeRule.onNodeWithText(string(R.string.pen_pal_request_withdraw)).assertIsNotEnabled()
        late.complete(Unit)
        composeRule.waitForIdle()

        composeRule.onNodeWithText(string(R.string.pen_pal_requests_empty)).assertExists()
    }

    @Test
    fun `an answer refused says why and keeps the request`() {
        backend.answer("accept lin") { throw PenPalRefusedException(PenPalRefusal.REQUEST_UNAVAILABLE, 409) }
        showPage(PenPalRequestLists(listOf(lin), emptyList()))

        tap(R.string.pen_pal_accept)

        composeRule.onNodeWithText(string(R.string.pen_pal_request_unavailable)).assertExists()
        composeRule.onNodeWithText("林小美").assertExists()
    }

    @Test
    fun `requests that could not be read say why, TigerSync off by its name`() {
        backend.answer("requests") { throw IOException("offline") }
        blocked = PenPalPairingFailure.NEEDS_SYNC
        showPage()

        composeRule.onNodeWithText(string(R.string.pen_pal_needs_sync)).assertExists()
    }

    @Test
    fun `a sign-out closes the page`() {
        showPage(none)

        signedIn.value = false
        composeRule.waitForIdle()

        assertEquals(listOf("back"), done)
    }
}
