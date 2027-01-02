package org.ntust.app.tigerduck.ui.screen.penpals

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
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
import org.ntust.app.tigerduck.penpal.PenPalBlock
import org.ntust.app.tigerduck.penpal.PenPalBlocks
import org.ntust.app.tigerduck.penpal.PenPalRefusal
import org.ntust.app.tigerduck.penpal.PenPalRefusedException
import org.ntust.app.tigerduck.penpal.PenPalReport
import org.ntust.app.tigerduck.penpal.PenPalReportReason
import org.ntust.app.tigerduck.penpal.PenPalRequestLists
import org.ntust.app.tigerduck.penpal.PenPalRequestStore
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException

/** The blocked students' page and the report's, as iOS's PenPalBlockedView and PenPalReportView. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h1400dp")
class PenPalBlockAndReportTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val backend = FakePenPalBackend()
    private val signIn = SignInSeries().current
    private val done = mutableListOf<String>()

    private fun string(id: Int) = composeRule.activity.getString(id)

    private fun tap(id: Int) {
        composeRule.onNodeWithText(string(id)).performClick()
        composeRule.waitForIdle()
    }

    private fun showBlocked() {
        val viewModel = PenPalBlockedViewModel(PenPalBlocks(backend, DemoPenPalBlocks()) { false }, MutableStateFlow(true), signIn, scope)
        composeRule.setContent { MaterialTheme { PenPalBlockedScreen({ done += "back" }, viewModel, noPictures()) } }
        composeRule.waitForIdle()
    }

    @Test
    fun `an unblocked student leaves the list, and one that failed stays with why`() {
        backend.answer("blocks") { listOf(PenPalBlock("B11300001", "林小美")) }
        backend.answer("unblock B11300001") { throw IOException("offline") }
        backend.answer("unblock B11300001") { }
        showBlocked()

        tap(R.string.pen_pal_unblock)
        composeRule.onNodeWithText(string(R.string.error_network_unavailable)).assertExists()
        tap(R.string.action_got_it)
        composeRule.onNodeWithText("林小美").assertExists()
        tap(R.string.pen_pal_unblock)

        composeRule.onNodeWithText("林小美").assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.pen_pal_blocked_empty)).assertExists()
    }

    @Test
    fun `a list that could not be read says so rather than that no one is blocked`() {
        backend.answer("blocks") { throw IOException("offline") }
        showBlocked()

        composeRule.onNodeWithText(string(R.string.error_network_unavailable)).assertExists()
        composeRule.onNodeWithText(string(R.string.pen_pal_blocked_empty)).assertDoesNotExist()

        backend.answer("blocks") { listOf(PenPalBlock("B11300001", "林小美")) }
        tap(R.string.action_retry)
        composeRule.onNodeWithText("林小美").assertExists()
    }

    private fun showReport() {
        val store = PenPalRequestStore(
            RuntimeEnvironment.getApplication().getSharedPreferences("pen_pal_requests", 0), backend, DemoPenPalBlocks(), { false }, { null }, {},
        )
        val viewModel = PenPalReportViewModel("B11300001", "林小美", store, MutableStateFlow(true), signIn, scope)
        composeRule.setContent { MaterialTheme { PenPalReportScreen({ done += "back" }, viewModel) } }
        composeRule.waitForIdle()
    }

    @Test
    fun `a report carries the reason, the details and the block, which is on, and closes once read`() {
        backend.answer("report B11300001") { }
        backend.answer("requests") { PenPalRequestLists(emptyList(), emptyList()) }
        showReport()
        composeRule.onNodeWithText(string(R.string.pen_pal_report_harassment)).assertIsSelected()
        composeRule.onNodeWithText(string(R.string.pen_pal_report_block)).assertIsOn()

        tap(R.string.pen_pal_report_impersonation)
        composeRule.onNode(hasSetTextAction()).performTextInput(" Not them \n")
        tap(R.string.action_send)

        assertEquals(listOf(PenPalReport("B11300001", PenPalReportReason.IMPERSONATION, "Not them", block = true)), backend.reports)
        composeRule.onNodeWithText(string(R.string.pen_pal_report_sent)).assertExists()
        assertEquals(emptyList<String>(), done)
        tap(R.string.action_got_it)
        assertEquals(listOf("back"), done)
    }

    @Test
    fun `a report refused keeps what was written`() {
        backend.answer("report B11300001") { throw PenPalRefusedException(PenPalRefusal.TOO_MANY_REPORTS, 429) }
        showReport()

        composeRule.onNode(hasSetTextAction()).performTextInput("What happened")
        tap(R.string.action_send)
        composeRule.onNodeWithText(string(R.string.pen_pal_code_too_many)).assertExists()
        tap(R.string.action_got_it)

        composeRule.onNodeWithText("What happened").assertExists()
        assertEquals(emptyList<String>(), done)
    }

    private fun back() {
        composeRule.onNodeWithContentDescription(string(R.string.action_back)).performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun `a report as it opened, or put back so, closes at once`() {
        showReport()
        tap(R.string.pen_pal_report_other)
        tap(R.string.pen_pal_report_block)
        tap(R.string.pen_pal_report_harassment)
        tap(R.string.pen_pal_report_block)
        back()
        assertEquals(listOf("back"), done)
    }

    @Test
    fun `a report with another reason picked, or the block off, asks before it is dropped, as iOS's`() {
        showReport()
        for ((change, putBack) in listOf(
            R.string.pen_pal_report_other to R.string.pen_pal_report_harassment,
            R.string.pen_pal_report_block to R.string.pen_pal_report_block,
        )) {
            tap(change)
            back()
            assertEquals(emptyList<String>(), done)
            tap(R.string.action_keep_editing)
            tap(putBack)
        }
    }

    @Test
    fun `a report with text in it asks before it is dropped`() {
        showReport()
        composeRule.onNode(hasSetTextAction()).performTextInput("What happened")
        back()
        assertEquals(emptyList<String>(), done)
        tap(R.string.action_keep_editing)
        composeRule.onNodeWithText("What happened").assertExists()

        back()
        tap(R.string.action_discard_changes)
        assertEquals(listOf("back"), done)
    }
}
