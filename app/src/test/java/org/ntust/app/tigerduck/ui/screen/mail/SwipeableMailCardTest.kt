package org.ntust.app.tigerduck.ui.screen.mail

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.mail.ComposeMode
import org.ntust.app.tigerduck.mail.mailSummary
import org.ntust.app.tigerduck.mail.model.MailRow
import org.ntust.app.tigerduck.ui.component.PAST_HALF_WAY
import org.ntust.app.tigerduck.ui.component.SHORT_OF_HALF_WAY
import org.ntust.app.tigerduck.ui.component.TO_THE_EDGE
import org.ntust.app.tigerduck.ui.component.swipeAcross
import org.ntust.app.tigerduck.ui.component.RestoreMidAnimation
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What a mail's card on the list does when it is swiped, pressed and held, or acted on by TalkBack. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SwipeableMailCardTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun text(@StringRes id: Int) = RuntimeEnvironment.getApplication().getString(id)

    /** Every callback the card made, in order. */
    private val calls = mutableListOf<String>()

    /** What the card is shown with; a test changes either while the card stays composed. */
    private var writing by mutableStateOf(false)

    private fun show(writing: Boolean = false, setContent: (@Composable () -> Unit) -> Unit = composeRule::setContent) {
        this.writing = writing
        setContent {
            SwipeableMailCard(
                row = MailRow("INBOX", mailSummary(1)),
                mailDomain = "mail.ntust.edu.tw",
                writing = this.writing,
                onClick = { calls += "open" },
                onToggleRead = { calls += "read" },
                onMove = { calls += "move" },
                onDelete = { calls += "delete" },
            )
        }
    }

    /** The card of a mail [flagged] or not, in a folder that keeps `\Flagged` or not ([canFlag]), #860. */
    private fun showWithFlag(flagged: Boolean = false, canFlag: Boolean = true) = composeRule.setContent {
        SwipeableMailCard(
            row = MailRow("INBOX", mailSummary(1).let { it.copy(flags = it.flags.copy(flagged = flagged)) }),
            mailDomain = "mail.ntust.edu.tw",
            writing = false,
            onClick = { calls += "open" },
            onToggleRead = { calls += "read" },
            onMove = { calls += "move" },
            onDelete = { calls += "delete" },
            onToggleFlag = { calls += "flag" }.takeIf { canFlag },
            onAnswer = { mode: ComposeMode -> calls += mode.name }.takeIf { canFlag },
        )
    }

    private fun card(): SemanticsNodeInteraction = composeRule.onNodeWithText("subject 1")

    private fun customActions(): List<String> =
        card().fetchSemanticsNode().config.getOrElse(SemanticsActions.CustomActions) { emptyList() }.map { it.label }

    /** Runs the card's custom accessibility action [label], as TalkBack's actions menu does. */
    private fun performAction(label: String) {
        val action = card().fetchSemanticsNode().config[SemanticsActions.CustomActions].single { it.label == label }
        composeRule.runOnIdle { action.action() }
    }

    /** Swipes the card, lets the swipe's fling-out run, and gives back what it called. */
    private fun swipe(towardRight: Boolean): List<String> {
        calls.clear()
        card().performTouchInput { if (towardRight) swipeRight() else swipeLeft() }
        composeRule.waitForIdle()
        return calls.toList()
    }

    /** Presses and holds the card, then taps the item [label] names in the menu that opens. */
    private fun pickFromMenu(@StringRes label: Int): List<String> {
        calls.clear()
        card().performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(text(label)).performClick()
        composeRule.waitForIdle()
        return calls.toList()
    }

    /** As a change of font size during the hide, which a pick waits out. */
    @Test
    fun `a pick made as the activity is made again still runs, once`() {
        val restoration = RestoreMidAnimation(composeRule)
        show { restoration.setContent(it) }
        card().performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithText(text(R.string.school_mail_delete)).performClick()
        composeRule.mainClock.advanceTimeByFrame()
        assertEquals("the sheet is on its way down", emptyList<String>(), calls)

        restoration.restore()
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        assertEquals(listOf("delete"), calls)

        restoration.restore()
        composeRule.waitForIdle()
        assertEquals(listOf("delete"), calls)
        composeRule.onNodeWithText(text(R.string.school_mail_delete)).assertDoesNotExist()
    }

    @Test
    fun `a swipe to the right toggles read and one to the left asks to delete`() {
        show()

        assertEquals(listOf("read"), swipe(towardRight = true))
        assertEquals(listOf("delete"), swipe(towardRight = false))
    }

    @Test
    fun `read toggles half way across, and a delete takes a swipe to the edge`() {
        show()
        fun swiped(share: Float): List<String> {
            calls.clear()
            card().swipeAcross(share)
            composeRule.waitForIdle()
            return calls.toList()
        }

        assertEquals(emptyList<String>(), swiped(SHORT_OF_HALF_WAY))
        assertEquals(listOf("read"), swiped(PAST_HALF_WAY))
        assertEquals(emptyList<String>(), swiped(-PAST_HALF_WAY))
        assertEquals(listOf("delete"), swiped(-TO_THE_EDGE))
    }

    @Test
    fun `a card held for its write in the middle of a swipe is back in place when it is given back`() {
        show()
        val left = card().fetchSemanticsNode().boundsInRoot.left
        // Partway through a swipe, short of the threshold, the card's write starts.
        card().performTouchInput {
            down(center)
            moveBy(Offset(-60f, 0f))
            moveBy(Offset(-60f, 0f))
        }
        composeRule.waitForIdle()
        assertTrue("the swipe never moved the card", card().fetchSemanticsNode().boundsInRoot.left < left)
        writing = true
        composeRule.waitForIdle()
        writing = false
        composeRule.waitForIdle()
        card().performTouchInput { up() }
        composeRule.waitForIdle()
        assertEquals("the card came back half swiped", left, card().fetchSemanticsNode().boundsInRoot.left)
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    fun `a tap opens the mail`() {
        show()

        card().performClick()
        assertEquals(listOf("open"), calls)
    }

    @Test
    fun `each item of the long press's menu does what it says`() {
        show()

        assertEquals(listOf("read"), pickFromMenu(R.string.school_mail_mark_read))
        assertEquals(listOf("move"), pickFromMenu(R.string.school_mail_move_to))
        assertEquals(listOf("delete"), pickFromMenu(R.string.school_mail_delete))
        composeRule.onNodeWithText(text(R.string.school_mail_move_to)).assertDoesNotExist()
    }

    @Test
    fun `TalkBack says what the long press opens, on a card it calls a button`() {
        show()

        val config = card().fetchSemanticsNode().config
        assertEquals(text(R.string.school_mail_message_actions), config[SemanticsActions.OnLongClick].label)
        assertEquals(Role.Button, config.getOrElseNullable(SemanticsProperties.Role) { null })
    }

    @Test
    fun `TalkBack can mark the mail read and delete it, which only a swipe does otherwise`() {
        show()

        assertEquals(listOf(text(R.string.school_mail_mark_read), text(R.string.school_mail_delete)), customActions())
        performAction(text(R.string.school_mail_delete))
        assertEquals(listOf("delete"), calls)
        calls.clear()
        performAction(text(R.string.school_mail_mark_read))
        assertEquals(listOf("read"), calls)
    }

    @Test
    fun `a card whose delete or move is still out offers nothing more`() {
        show(writing = true)

        card().assertIsNotEnabled()
        assertTrue("TalkBack can still act on it", customActions().isEmpty())
        card().performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        card().performTouchInput { swipeRight() }
        composeRule.waitForIdle()
        card().performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(text(R.string.school_mail_move_to)).assertDoesNotExist()
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    fun `where the folder keeps Flagged, a held card and TalkBack offer Flag between read and delete`() {
        showWithFlag()

        assertEquals(
            listOf(text(R.string.school_mail_mark_read), text(R.string.school_mail_flag), text(R.string.school_mail_delete)),
            customActions(),
        )
        assertEquals(listOf("flag"), pickFromMenu(R.string.school_mail_flag))
        calls.clear()
        performAction(text(R.string.school_mail_flag))
        assertEquals(listOf("flag"), calls)
    }

    @Test
    fun `a flagged mail shows its flag, and offers Unflag`() {
        showWithFlag(flagged = true)

        composeRule.onNodeWithContentDescription(text(R.string.school_mail_flagged), useUnmergedTree = true).assertExists()
        assertTrue(text(R.string.school_mail_unflag) in customActions())
        assertEquals(listOf("flag"), pickFromMenu(R.string.school_mail_unflag))
    }

    @Test
    fun `where the folder keeps no Flagged, nothing offers a flag`() {
        showWithFlag(canFlag = false)

        assertEquals(listOf(text(R.string.school_mail_mark_read), text(R.string.school_mail_delete)), customActions())
        card().performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(text(R.string.school_mail_move_to)).assertExists()
        composeRule.onNodeWithText(text(R.string.school_mail_flag)).assertDoesNotExist()
    }

    @Test
    fun `a held card answers or forwards its mail`() {
        showWithFlag()

        assertEquals(listOf("REPLY"), pickFromMenu(R.string.school_mail_reply))
        assertEquals(listOf("REPLY_ALL"), pickFromMenu(R.string.school_mail_reply_all))
        assertEquals(listOf("FORWARD"), pickFromMenu(R.string.school_mail_forward))
    }

    @Test
    fun `where the mail cannot be answered, the held card does not offer it`() {
        showWithFlag(canFlag = false)

        card().performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(text(R.string.school_mail_move_to)).assertExists()
        composeRule.onNodeWithText(text(R.string.school_mail_reply)).assertDoesNotExist()
    }

    @Test
    fun `a mail not flagged shows no flag`() {
        showWithFlag(flagged = false)

        composeRule.onNodeWithContentDescription(text(R.string.school_mail_flagged), useUnmergedTree = true).assertDoesNotExist()
    }
}
