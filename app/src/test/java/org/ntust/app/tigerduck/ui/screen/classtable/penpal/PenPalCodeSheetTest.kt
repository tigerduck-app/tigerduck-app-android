package org.ntust.app.tigerduck.ui.screen.classtable.penpal

import android.app.Application
import android.content.ClipDescription
import android.content.ClipboardManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.appicon.AppIcon
import org.ntust.app.tigerduck.penpal.FakePenPalBackend
import org.ntust.app.tigerduck.penpal.PairedPenPal
import org.ntust.app.tigerduck.penpal.PenPalCodeModel
import org.ntust.app.tigerduck.penpal.PenPalLink
import org.ntust.app.tigerduck.penpal.PenPalPairingFailure
import org.ntust.app.tigerduck.penpal.PenPalStudent
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Duration
import java.time.Instant

/** The pairing code's sheet and its prompts, as iOS's PenPalCodeSheet and PenPalPrompts show them. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h900dp")
class PenPalCodeSheetTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val app: Application get() = RuntimeEnvironment.getApplication()

    private fun string(id: Int, vararg args: Any) = app.getString(id, *args)

    private val backend = FakePenPalBackend()

    /** The demo's model, whose code is made on the device: a sheet with a code and no request. */
    private fun demoModel() = PenPalCodeModel(
        signIn = SignInSeries(demo = true).current,
        studentId = "B11300000",
        backend = backend,
        blocked = { PenPalPairingFailure.DEMO },
        demoAccount = true,
        refresh = {},
        naming = { _, _, _ -> },
        clock = { NOW },
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
    )

    @Test
    fun `the sheet shows the code with its owner and time left, and copies its link`() {
        val model = demoModel()
        composeRule.setContent {
            PenPalCodeSheet(model, AppIcon.DEFAULT, onAnswer = { false }, onDismiss = {}, onScan = {}, onOpenSyncSettings = {}, clock = { NOW })
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithContentDescription(string(R.string.a11y_pen_pal_code_qr)).assertExists()
        composeRule.onNodeWithText("B11300000").assertExists()
        composeRule.onNode(hasText("10:00"), useUnmergedTree = true).assertExists()
        composeRule.onNode(hasContentDescription(string(R.string.a11y_pen_pal_code_time)), useUnmergedTree = true).assertExists()

        composeRule.onNodeWithContentDescription(string(R.string.class_table_share_copy_link)).performClick()
        val copied = app.getSystemService(ClipboardManager::class.java).primaryClip!!
        val link = copied.getItemAt(0).text.toString()
        // Chat apps make no link of the code's own HTTPS://.
        assertEquals("https://share.tigerduck.app/PENPAL/" + "0".repeat(26), link)
        assertEquals(PenPalLink.code(PenPalLink.DEMO), PenPalLink.code(link))
        // A secret for its 10 minutes: the system's clipboard preview hides it.
        assertTrue(copied.description.extras!!.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE))
        assertTrue(backend.requests.isEmpty())
    }

    @Test
    fun `Scan sits at the top start, and closes the sheet before it opens the scanner`() {
        val calls = mutableListOf<String>()
        composeRule.setContent {
            PenPalCodeSheet(
                demoModel(), AppIcon.DEFAULT, onAnswer = { false },
                onDismiss = { calls += "dismiss" }, onScan = { calls += "scan" }, onOpenSyncSettings = {}, clock = { NOW },
            )
        }
        val scan = composeRule.onNodeWithContentDescription(string(R.string.action_scan))
        val title = composeRule.onNodeWithText(string(R.string.class_table_share)).getUnclippedBoundsInRoot()
        val done = composeRule.onNodeWithText(string(R.string.action_done)).getUnclippedBoundsInRoot()
        assertTrue(scan.getUnclippedBoundsInRoot().right <= title.left)
        assertTrue(title.right <= done.left)

        scan.performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("dismiss", "scan"), calls)
    }

    /** As iOS's inline title: in the middle of the sheet, whatever the buttons at either side take. */
    @Test
    @Config(qualifiers = "zh-rTW-w411dp-h900dp")
    fun `the title stands in the middle of the sheet`() {
        composeRule.setContent {
            PenPalCodeSheet(demoModel(), AppIcon.DEFAULT, onAnswer = { false }, onDismiss = {}, onScan = {}, onOpenSyncSettings = {}, clock = { NOW })
        }
        val title = composeRule.onNodeWithText(string(R.string.class_table_share)).getUnclippedBoundsInRoot()
        assertEquals(411f / 2, (title.left + title.right).value / 2, 1f)
    }

    @Test
    fun `a close under way when the activity is made again still finishes, then opens the scanner`() {
        val calls = mutableListOf<String>()
        val restoration = StateRestorationTester(composeRule)
        val model = demoModel()
        restoration.setContent {
            PenPalCodeSheet(
                model, AppIcon.DEFAULT, onAnswer = { false },
                onDismiss = { calls += "dismiss" }, onScan = { calls += "scan" }, onOpenSyncSettings = {}, clock = { NOW },
            )
        }
        composeRule.waitForIdle()
        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithContentDescription(string(R.string.action_scan)).performClick()
        composeRule.mainClock.advanceTimeByFrame()
        // As a rotation during the hide.
        restoration.emulateSavedInstanceStateRestore()
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()

        assertEquals(listOf("dismiss", "scan"), calls)
    }

    @Test
    fun `a request asks to accept or refuse, and waits while it is answered`() {
        val answers = mutableListOf<PenPalAnswer>()
        var busy by mutableStateOf(false)
        composeRule.setContent { PenPalPrompts(PenPalPrompt.Asked(PenPalStudent("B11300009", "王小明")), busy) { answers += it } }

        composeRule.onNodeWithText(string(R.string.pen_pal_request_title)).assertExists()
        composeRule.onNodeWithText("王小明 B11300009").assertExists()
        composeRule.onNodeWithText(string(R.string.pen_pal_accept)).performClick()
        composeRule.onNodeWithText(string(R.string.pen_pal_refuse)).performClick()
        assertEquals(listOf(PenPalAnswer.Accept, PenPalAnswer.Refuse), answers)

        composeRule.runOnIdle { busy = true }
        composeRule.onNodeWithText(string(R.string.pen_pal_accept)).assertIsNotEnabled()
        composeRule.onNodeWithText(string(R.string.pen_pal_refuse)).assertIsNotEnabled()
    }

    @Test
    fun `an accept that got no answer says so until dismissed, then the request asks again`() {
        var state by mutableStateOf(CODE.copy(asker = PenPalStudent("B11300009", "王小明"), failure = PenPalPairingFailure.UNREACHABLE))
        composeRule.setContent {
            PenPalPrompts(state.prompt, busy = false) { if (it is PenPalAnswer.Dismissed) state = state.copy(failure = null) }
        }

        composeRule.onNodeWithText(string(R.string.error_network_unavailable)).assertExists()
        composeRule.onNodeWithText(string(R.string.pen_pal_accept)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.action_got_it)).performClick()

        composeRule.onNodeWithText(string(R.string.error_network_unavailable)).assertDoesNotExist()
        composeRule.onNodeWithText("王小明 B11300009").assertExists()
        composeRule.onNodeWithText(string(R.string.pen_pal_accept)).assertExists()
    }

    @Test
    fun `the nickname step offers the default, and Done names the pen pal with what was typed`() {
        val answers = mutableListOf<PenPalAnswer>()
        val paired = PairedPenPal("0b6f2b0e-52c7-4b0c-9e0f-6a1f4c1d2e3f", PenPalStudent("B11300009", "王小明"))
        composeRule.setContent { PenPalPrompts(PenPalPrompt.Paired(paired), busy = false) { answers += it } }

        composeRule.onNodeWithText(string(R.string.pen_pal_added_title)).assertExists()
        composeRule.onNodeWithText(string(R.string.pen_pal_added_message)).assertExists()
        composeRule.onNode(hasText("王小明"), useUnmergedTree = true).assertExists()
        composeRule.onNode(hasSetTextAction() and hasText(string(R.string.class_table_nickname))).performTextInput("小明")
        composeRule.onNodeWithText(string(R.string.action_done)).performClick()

        assertEquals(listOf(PenPalAnswer.Name("小明")), answers)
    }

    @Test
    fun `the keyboard's Done names the pen pal, as the button does`() {
        val answers = mutableListOf<PenPalAnswer>()
        val paired = PairedPenPal("0b6f2b0e-52c7-4b0c-9e0f-6a1f4c1d2e3f", PenPalStudent("B11300009", "王小明"))
        composeRule.setContent { PenPalPrompts(PenPalPrompt.Paired(paired), busy = false) { answers += it } }

        val field = composeRule.onNode(hasSetTextAction() and hasText(string(R.string.class_table_nickname)))
        field.performTextInput("小明")
        field.performImeAction()

        assertEquals(listOf(PenPalAnswer.Name("小明")), answers)
    }

    @Test
    fun `turning TigerSync on is offered in its settings, and any other failure is confirmed`() {
        val answers = mutableListOf<PenPalAnswer>()
        var failure by mutableStateOf(PenPalPairingFailure.NEEDS_SYNC)
        composeRule.setContent { PenPalPrompts(PenPalPrompt.Failed(failure), busy = false) { answers += it } }
        composeRule.onNodeWithText(string(R.string.pen_pal_needs_sync)).assertExists()
        composeRule.onNodeWithText(string(R.string.action_go_to_settings)).performClick()
        composeRule.onNodeWithText(string(R.string.action_cancel)).performClick()

        composeRule.runOnIdle { failure = PenPalPairingFailure.OWN_CODE }
        composeRule.onNodeWithText(string(R.string.class_table_import_failed)).assertExists()
        composeRule.onNodeWithText(string(R.string.class_table_import_own_code_message)).assertExists()
        composeRule.onNodeWithText(string(R.string.action_got_it)).performClick()

        // The one who scanned is told in a dialog.
        composeRule.runOnIdle { failure = PenPalPairingFailure.TOO_MANY_TRIES }
        composeRule.onNodeWithText(string(R.string.pen_pal_code_too_many)).assertExists()

        assertEquals(
            listOf(
                PenPalAnswer.OpenSyncSettings,
                PenPalAnswer.Dismissed(PenPalPairingFailure.NEEDS_SYNC),
                PenPalAnswer.Dismissed(PenPalPairingFailure.OWN_CODE),
            ),
            answers,
        )
    }

    @Test
    fun `the prompt is the pairing first, then a failure but one told in the code's place, then a request`() {
        val asker = PenPalStudent("B11300009", "王小明")
        val paired = PairedPenPal("0b6f2b0e-52c7-4b0c-9e0f-6a1f4c1d2e3f", asker)
        val asked = CODE.copy(asker = asker)
        assertEquals(PenPalPrompt.Asked(asker), asked.prompt)
        assertEquals(PenPalPrompt.Failed(PenPalPairingFailure.LIMIT), asked.copy(failure = PenPalPairingFailure.LIMIT).prompt)
        for (passing in listOf(PenPalPairingFailure.UNREACHABLE, PenPalPairingFailure.TOO_MANY_TRIES)) {
            val failed = asked.copy(failure = passing)
            assertEquals(PenPalPrompt.Failed(passing), failed.prompt)
            assertNull(failed.failureInPlaceOfCode)
            // No code to stand over: the sheet says it in the code's place, and goes on trying.
            val unissued = PenPalCodeModel.State(failure = passing)
            assertNull(unissued.prompt)
            assertEquals(passing, unissued.failureInPlaceOfCode)
        }
        assertEquals(PenPalPrompt.Paired(paired), asked.copy(paired = paired, failure = PenPalPairingFailure.LIMIT).prompt)
        assertNull(PenPalCodeModel.State().prompt)
    }

    @Test
    fun `the sheet closes after a failure a new code cannot help, as iOS's does`() {
        assertEquals(
            setOf(
                PenPalPairingFailure.NEEDS_SYNC, PenPalPairingFailure.LIMIT, PenPalPairingFailure.DEMO,
                PenPalPairingFailure.FDROID, PenPalPairingFailure.SIGNED_OUT,
            ),
            PenPalPairingFailure.entries.filter { it.closesCodeSheet }.toSet(),
        )
    }

    @Test
    fun `the time left reads in minutes and seconds, rounded up, never below zero`() {
        val expires = NOW.plus(Duration.ofMinutes(10))
        assertEquals("10:00", timeLeft(expires, NOW))
        assertEquals("9:59", timeLeft(expires, NOW.plusMillis(1_000)))
        assertEquals("9:59", timeLeft(expires, NOW.plusMillis(1_001).minusMillis(1)))
        assertEquals("0:01", timeLeft(expires, expires.minusMillis(1)))
        assertEquals("0:00", timeLeft(expires, expires.plusSeconds(5)))
    }

    private companion object {
        val NOW: Instant = Instant.ofEpochSecond(1_796_780_700)
        val CODE = PenPalCodeModel.State(code = PenPalCodeModel.Code("id", "link", NOW))
    }
}
