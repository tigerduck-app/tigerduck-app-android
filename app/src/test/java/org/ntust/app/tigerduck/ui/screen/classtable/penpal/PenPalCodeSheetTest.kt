package org.ntust.app.tigerduck.ui.screen.classtable.penpal

import android.app.Application
import android.content.ClipboardManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.appicon.AppIcon
import org.ntust.app.tigerduck.penpal.FakePenPalBackend
import org.ntust.app.tigerduck.penpal.OwnPenPalLink
import org.ntust.app.tigerduck.penpal.PenPalLink
import org.ntust.app.tigerduck.penpal.PenPalLinkModel
import org.ntust.app.tigerduck.penpal.PenPalLinkStore
import org.ntust.app.tigerduck.penpal.PenPalPairingFailure
import org.ntust.app.tigerduck.penpal.PenPalStudent
import org.ntust.app.tigerduck.penpal.quietPenPalLink
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.ui.component.RestoreMidAnimation
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The pairing code's sheet and its prompts, as iOS's PenPalCodeSheet and PenPalPrompts show them. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h900dp")
class PenPalCodeSheetTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val app: Application get() = RuntimeEnvironment.getApplication()

    /** The sheet's own, past the scrim, which TalkBack closes it with under the same words. */
    private val closeButton get() =
        hasContentDescription(string(R.string.action_close)) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)

    private fun string(id: Int, vararg args: Any) = app.getString(id, *args)

    private val demoSignIn = SignInSeries(demo = true).current

    /** The demo's model, whose link no backend gave: a sheet with a code and no request. */
    private fun demoModel() = PenPalLinkModel(demoSignIn, "B11300000", quietPenPalLink(app), { true }, { PenPalPairingFailure.DEMO })

    private fun showSheet(
        model: PenPalLinkModel = demoModel(),
        onSave: suspend (String, PenPalStudent?) -> Boolean = { _, _ -> true },
    ) = composeRule.setContent { PenPalCodeSheet(model, AppIcon.DEFAULT, onDismiss = {}, onScan = {}, onOpenSyncSettings = {}, onSave = onSave) }

    @Test
    fun `the sheet shows the code with its owner, and copies its link from the share menu`() {
        showSheet()
        composeRule.waitForIdle()

        composeRule.onNodeWithContentDescription(string(R.string.a11y_pen_pal_code_qr)).assertExists()
        composeRule.onNodeWithText("B11300000").assertExists()

        composeRule.onNodeWithContentDescription(string(R.string.pen_pal_link_share)).performClick()
        composeRule.onNodeWithText(string(R.string.pen_pal_link_copy)).performClick()
        val link = app.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString()
        // Chat apps make no link of the code's own HTTPS://.
        assertEquals("https://share.tigerduck.app/PENPAL/" + "0".repeat(26), link)
        assertEquals(PenPalLink.code(PenPalLink.DEMO), PenPalLink.code(link))
    }

    /** The narrowest window Android gives an app, where `PenPalQrCodeTest` reads the code back. */
    @Test
    @Config(qualifiers = "w220dp-h600dp-mdpi")
    fun `the code is a whole square in the narrowest window`() {
        showSheet()
        composeRule.waitForIdle()
        val code = composeRule.onNodeWithContentDescription(string(R.string.a11y_pen_pal_code_qr)).getUnclippedBoundsInRoot()
        assertEquals(180f, (code.right - code.left).value, 1f)
        assertEquals(180f, (code.bottom - code.top).value, 1f)
    }

    /** As the library page, for the scanner it is held up to (iOS's `brightensScreen`). */
    @Test
    fun `the screen is at its brightest while the code is up, and as it was after`() {
        val window = composeRule.activity.window
        fun brightness() = window.attributes.screenBrightness
        composeRule.runOnUiThread { window.attributes = window.attributes.apply { screenBrightness = 0.3f } }
        var shown by mutableStateOf(true)
        val backend = FakePenPalBackend()
        val answer = CompletableDeferred<OwnPenPalLink>()
        backend.answer("link") { answer.await() }
        val store = PenPalLinkStore(app.getSharedPreferences("pen_pal_link", 0), backend, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        val model = PenPalLinkModel(SignInSeries().current, "B11300000", store, { false }, { null })
        composeRule.setContent { if (shown) PenPalCodeSheet(model, AppIcon.DEFAULT, onDismiss = {}, onScan = {}, onOpenSyncSettings = {}, onSave = { _, _ -> true }) }
        composeRule.runOnIdle { assertEquals("no code yet", 0.3f, brightness()) }

        answer.complete(OwnPenPalLink(PenPalLink.DEMO, PenPalStudent("B11300000", "王小華")))
        composeRule.runOnIdle { assertEquals(1f, brightness()) }

        shown = false
        composeRule.runOnIdle { assertEquals(0.3f, brightness()) }
    }

    @Test
    fun `the save button says the picture was saved, and a dialog that it was not`() {
        val saves = mutableListOf<Pair<String, PenPalStudent?>>()
        var works = true
        showSheet { link, owner -> saves += link to owner; works }
        composeRule.mainClock.autoAdvance = false

        composeRule.onNodeWithContentDescription(string(R.string.a11y_pen_pal_code_save)).performClick()
        composeRule.mainClock.advanceTimeBy(500)
        composeRule.onNodeWithContentDescription(string(R.string.pen_pal_code_saved)).assertExists()
        assertEquals(listOf<Pair<String, PenPalStudent?>>(PenPalLink.DEMO to PenPalStudent("B11300000", null)), saves)
        composeRule.mainClock.advanceTimeBy(3_000)
        composeRule.onNodeWithContentDescription(string(R.string.a11y_pen_pal_code_save)).assertExists()

        works = false
        composeRule.onNodeWithContentDescription(string(R.string.a11y_pen_pal_code_save)).performClick()
        composeRule.mainClock.advanceTimeBy(500)
        composeRule.onNodeWithText(string(R.string.pen_pal_code_save_failed)).assertExists()
    }

    /** With no link kept: one that was read stands over a read that failed. */
    @Test
    fun `a link that could not be read says so in the code's place, and is read again until it is`() {
        val backend = FakePenPalBackend()
        backend.answer("link") { throw IOException("offline") }
        backend.answer("link") { OwnPenPalLink(PenPalLink.DEMO, PenPalStudent("B11300000", "王小華")) }
        val store = PenPalLinkStore(app.getSharedPreferences("pen_pal_link", 0), backend, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        composeRule.mainClock.autoAdvance = false
        showSheet(PenPalLinkModel(SignInSeries().current, "B11300000", store, { false }, { null }))
        composeRule.mainClock.advanceTimeBy(1_000)

        composeRule.onNodeWithText(string(R.string.error_network_unavailable)).assertExists()
        composeRule.onNodeWithContentDescription(string(R.string.pen_pal_link_share)).assertIsNotEnabled()
        assertEquals(1, backend.count("link"))

        composeRule.mainClock.advanceTimeBy(RETRY_MILLIS)
        composeRule.onNodeWithContentDescription(string(R.string.a11y_pen_pal_code_qr)).assertExists()
        composeRule.onNodeWithText("王小華").assertExists()
        composeRule.mainClock.advanceTimeBy(RETRY_MILLIS * 2)
        assertEquals("read once, it is not read again", 2, backend.count("link"))
    }

    @Test
    fun `Scan sits at the top start, and closes the sheet before it opens the scanner`() {
        val calls = mutableListOf<String>()
        composeRule.setContent {
            PenPalCodeSheet(
                demoModel(), AppIcon.DEFAULT,
                onDismiss = { calls += "dismiss" }, onScan = { calls += "scan" }, onOpenSyncSettings = {}, onSave = { _, _ -> true },
            )
        }
        val scan = composeRule.onNodeWithContentDescription(string(R.string.a11y_pen_pal_scan_code))
        val title = composeRule.onNodeWithText(string(R.string.pen_pal_my_code)).getUnclippedBoundsInRoot()
        val close = composeRule.onNode(closeButton).getUnclippedBoundsInRoot()
        assertTrue(scan.getUnclippedBoundsInRoot().right <= title.left)
        assertTrue(title.right <= close.left)

        scan.performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("dismiss", "scan"), calls)
    }

    /** As iOS's inline title: in the middle of the sheet, whatever the buttons at either side take. */
    @Test
    @Config(qualifiers = "zh-rTW-w411dp-h900dp")
    fun `the title stands in the middle of the sheet`() {
        composeRule.setContent {
            PenPalCodeSheet(demoModel(), AppIcon.DEFAULT, onDismiss = {}, onScan = {}, onOpenSyncSettings = {}, onSave = { _, _ -> true })
        }
        val title = composeRule.onNodeWithText(string(R.string.pen_pal_my_code)).getUnclippedBoundsInRoot()
        assertEquals(411f / 2, (title.left + title.right).value / 2, 1f)
    }

    @Test
    fun `a close under way when the activity is made again still finishes, then opens the scanner`() {
        val calls = mutableListOf<String>()
        val restoration = RestoreMidAnimation(composeRule)
        val model = demoModel()
        restoration.setContent {
            PenPalCodeSheet(
                model, AppIcon.DEFAULT,
                onDismiss = { calls += "dismiss" }, onScan = { calls += "scan" }, onOpenSyncSettings = {}, onSave = { _, _ -> true },
            )
        }
        composeRule.waitForIdle()
        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithContentDescription(string(R.string.a11y_pen_pal_scan_code)).performClick()
        composeRule.mainClock.advanceTimeByFrame()
        // As a change of font size during the hide.
        restoration.restore()
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()

        assertEquals(listOf("dismiss", "scan"), calls)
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
    fun `only a read that may pass by itself is made again, and told in the code's place`() {
        assertEquals(
            setOf(PenPalPairingFailure.TOO_MANY_TRIES, PenPalPairingFailure.UNREACHABLE),
            PenPalPairingFailure.entries.filter { it.mayPassByItself }.toSet(),
        )
    }
}
