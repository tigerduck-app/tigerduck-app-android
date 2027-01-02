package org.ntust.app.tigerduck.ui.screen.mail

import android.app.Application
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.core.view.children
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.mail.MailError
import org.ntust.app.tigerduck.mail.mailSummary
import org.ntust.app.tigerduck.mail.model.MailBody
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** A held card's sheet: the mail over its actions, whatever the window and the text size. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w411dp-h891dp")
class MailRowMenuTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun text(@StringRes id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private val calls = mutableListOf<String>()
    private var shown by mutableStateOf(true)

    private fun showMenu() {
        composeRule.setContent {
            if (shown) MailRowMenu(
                onDismiss = { calls += "dismiss"; shown = false }, onOpen = { calls += "open" },
                preview = { onOpen -> Box(Modifier.fillMaxSize().testTag("mail")) { TextButton(onOpen) { Text("the mail") } } },
                onAnswer = { calls += it.name }, isRead = false, readLabel = text(R.string.school_mail_mark_read), onToggleRead = { calls += "read" },
                flagLabel = text(R.string.school_mail_flag), onToggleFlag = { calls += "flag" }, onMove = { calls += "move" }, onDelete = { calls += "delete" },
            )
        }
        composeRule.waitForIdle()
    }

    private fun previewAndMenu() =
        composeRule.onNodeWithTag("mail").getUnclippedBoundsInRoot() to composeRule.onNodeWithText(text(R.string.school_mail_reply)).getUnclippedBoundsInRoot()

    @Test
    fun `the mail is over its actions, with room for each of them`() {
        showMenu()
        val (mail, reply) = previewAndMenu()
        val delete = composeRule.onNodeWithText(text(R.string.school_mail_delete)).getUnclippedBoundsInRoot()

        assertTrue("$mail over $reply", mail.bottom <= reply.top && mail.height > 250.dp)
        assertTrue("$delete", delete.bottom <= 891.dp)
        assertTrue("some of the list shows above it: $mail", mail.top > 24.dp)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp", fontScale = 2f)
    fun `at 200 percent text the mail keeps room, and every action is in reach`() {
        showMenu()
        val (mail, reply) = previewAndMenu()
        assertTrue(mail.bottom <= reply.top && mail.height >= 160.dp)

        composeRule.onNodeWithText(text(R.string.school_mail_delete)).performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("dismiss", "delete"), calls)
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-land")
    fun `in a low window the mail and the actions scroll together`() {
        showMenu()
        assertEquals(160f, composeRule.onNodeWithTag("mail").getUnclippedBoundsInRoot().height.value, 1f)

        composeRule.onNodeWithText(text(R.string.school_mail_delete)).performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("dismiss", "delete"), calls)
    }

    @Test
    fun `a pick closes the sheet, then runs, once`() {
        showMenu()
        // Two fingers, or two taps before the sheet has moved: the later pick is none.
        val picks = listOf(R.string.school_mail_forward, R.string.school_mail_delete)
            .map { composeRule.onNodeWithText(text(it)).fetchSemanticsNode().config[SemanticsActions.OnClick].action!! }
        composeRule.runOnIdle { picks.forEach { it() } }
        composeRule.waitForIdle()
        assertEquals(listOf("dismiss", "FORWARD"), calls)
        composeRule.onNodeWithTag("mail").assertDoesNotExist()
    }

    @Test
    fun `the mail opens from its preview once the sheet is gone, and Back only closes it`() {
        showMenu()
        composeRule.onNodeWithText("the mail").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("dismiss", "open"), calls)

        calls.clear()
        composeRule.runOnIdle { shown = true }
        composeRule.waitForIdle()
        val window = ShadowDialog.getLatestDialog() as ComponentDialog
        composeRule.runOnIdle { window.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
        assertEquals(listOf("dismiss"), calls)
    }

    /** Whoever holds a card under TalkBack is after its actions; the mail is read after them. */
    @Test
    fun `TalkBack reads the actions ahead of the mail`() {
        showMenu()
        val ahead = SemanticsMatcher("read first") { it.config.getOrElse(SemanticsProperties.TraversalIndex) { 0f } < 0f }
        composeRule.onNode(ahead and hasAnyDescendant(hasText(text(R.string.school_mail_reply)))).assertExists()
        composeRule.onNode(ahead and hasAnyDescendant(hasText("the mail"))).assertDoesNotExist()
    }

    @Test
    fun `the preview fills what the menu leaves, no more than the iPhone's share and no less than it needs`() {
        assertEquals(480f, previewHeight(800.dp, 200.dp).value, 0.1f)
        assertEquals(352f, previewHeight(800.dp, 400.dp).value, 0.1f)
        assertEquals(160f, previewHeight(360.dp, 400.dp).value, 0.1f)
    }

    /** [body] as [MailPeekViewModel.read] has it. */
    private fun shown(body: MailBody) =
        MailPeek.Shown(renderMail(mailSummary(1), body, allowRemote = false, MailHtmlTheme.LIGHT, null, "mail.ntust.edu.tw").withoutLinks())

    private fun webView(view: View = composeRule.activity.window.decorView): WebView? =
        view as? WebView ?: (view as? ViewGroup)?.children?.firstNotNullOfOrNull { webView(it) }

    private fun showPage(peek: MailPeek) {
        composeRule.setContent {
            MailPeekPage(mailSummary(1), peek, MailHtmlTheme.LIGHT, "mail.ntust.edu.tw", null, 100, onOpen = { calls += "open" }, onRetry = { calls += "retry" })
        }
        composeRule.waitForIdle()
    }

    @Test
    fun `a tap anywhere on the mail opens it, on a link too`() {
        val body = MailBody(null, "https://example.com/a", emptyList(), emptyMap())
        showPage(shown(body))

        composeRule.onNodeWithText("https://example.com/a").performTouchInput { click(topLeft) }
        composeRule.onNodeWithText("https://example.com/a").performTouchInput { click(center) }
        composeRule.waitForIdle()
        assertEquals(listOf("open", "open"), calls)
    }

    @Test
    fun `a tap under a short mail opens it`() {
        showPage(shown(MailBody(null, "ok", emptyList(), emptyMap())))
        composeRule.onRoot().performTouchInput { click(bottomCenter.copy(y = bottom - 10)) }
        composeRule.waitForIdle()
        assertEquals(listOf("open"), calls)
    }

    @Test
    fun `a mail out of reach opens at a tap on its header, and its Retry only tries again`() {
        showPage(MailPeek.Failed(MailError.Network()))
        composeRule.onNodeWithText("subject 1").performTouchInput { click() }
        composeRule.waitForIdle()
        assertEquals(listOf("open"), calls)

        composeRule.onNodeWithText(text(R.string.action_retry)).performTouchInput { click() }
        composeRule.waitForIdle()
        assertEquals(listOf("open", "retry"), calls)
    }

    /** A WebView takes no touch here: it would keep the tap, and the drag from the page's own scroll. */
    @Test
    fun `a formatted mail opens at a tap on its text, and scrolls at a drag`() {
        showPage(shown(MailBody("<p>Hello</p>", null, emptyList(), emptyMap())))
        val view = webView()!!
        val touches = mutableListOf<MotionEvent>()
        composeRule.runOnUiThread {
            view.setOnTouchListener { _, event -> touches += event; true }
            view.minimumHeight = 5_000
            view.requestLayout()
        }
        composeRule.waitForIdle()
        // Robolectric's WebView takes no layout, which its provider would do: the room it was given.
        composeRule.runOnUiThread { (view.parent as View).let { view.right = it.width; view.bottom = it.height } }
        assertTrue("under the whole window: ${view.width} by ${view.height}", view.width > 300 && view.height >= 5_000)
        val before = composeRule.onNodeWithText("subject 1").getUnclippedBoundsInRoot().top

        composeRule.onRoot().performTouchInput { swipeUp() }
        composeRule.waitForIdle()
        assertTrue(composeRule.onNodeWithText("subject 1").getUnclippedBoundsInRoot().top < before)
        assertEquals(emptyList<String>(), calls)

        composeRule.onRoot().performTouchInput { click() }
        composeRule.waitForIdle()
        assertEquals(listOf("open"), calls)
        assertEquals(0, touches.size)
    }

    @Test
    fun `a long mail scrolls in its preview, which opens nothing`() {
        val body = MailBody(null, "line\n".repeat(200), emptyList(), emptyMap())
        showPage(shown(body))

        val before = composeRule.onNodeWithText("subject 1").getUnclippedBoundsInRoot().top
        composeRule.onRoot().performTouchInput { swipeUp() }
        composeRule.waitForIdle()
        assertTrue(composeRule.onNodeWithText("subject 1").getUnclippedBoundsInRoot().top < before)
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    fun `TalkBack opens the mail from its header`() {
        showPage(MailPeek.Loading)
        val header = composeRule.onNode(hasText("subject 1") and SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).fetchSemanticsNode()
        val open = header.config[SemanticsActions.OnClick]
        assertEquals(text(R.string.school_mail_open), open.label)
        composeRule.runOnIdle { open.action!!() }
        assertEquals(listOf("open"), calls)
    }

    @Test
    fun `a mail out of reach says why and offers Retry, one that will not parse says so`() {
        showPage(MailPeek.Failed(MailError.Network()))
        composeRule.onNodeWithText(text(R.string.school_mail_error_network)).assertExists()
        composeRule.onNodeWithText(text(R.string.action_retry)).performClick()
        assertEquals(listOf("retry"), calls)
    }

    /** The mail's WebView has a Retry of its own once its renderer is gone, under the layer a tap opens the mail by. */
    @Test
    fun `a mail whose WebView stopped is tried again by its Retry, which does not open it`() {
        val body = MailBody("<p>Hello</p>", null, emptyList(), emptyMap())
        showPage(shown(body))
        val stopped = webView()!!
        val gone = object : RenderProcessGoneDetail() {
            override fun didCrash() = true
            override fun rendererPriorityAtExit() = 0
        }
        composeRule.runOnIdle { stopped.webViewClient.onRenderProcessGone(stopped, gone) }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(text(R.string.action_retry)).performTouchInput { click() }
        composeRule.waitForIdle()
        assertEquals(emptyList<String>(), calls)
        assertTrue("a new WebView", webView().let { it != null && it !== stopped })

        composeRule.onNodeWithText("subject 1").performTouchInput { click() }
        composeRule.waitForIdle()
        assertEquals(listOf("open"), calls)
    }

    @Test
    fun `a mail that will not parse says so under its header`() {
        showPage(MailPeek.Unreadable)
        composeRule.onNodeWithText(text(R.string.school_mail_load_failed_title)).assertExists()
    }
}
