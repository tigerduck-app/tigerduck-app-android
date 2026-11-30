package org.ntust.app.tigerduck.ui.screen.whatsnew

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mail
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A line break in a page's copy starts a paragraph, a little apart from the one before it. */
@RunWith(RobolectricTestRunner::class)
// A plain Application: the real one is a Hilt app these tests do not need.
@Config(application = Application::class, qualifiers = "w384dp-h832dp-xxhdpi")
class WhatsNewParagraphsTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun text(s: String) = WhatsNewText(en = s, zhHant = s)

    @Test
    fun `each line of a page's body is a paragraph, with room above the next`() {
        val page = WhatsNewPage.Feature(
            id = "paragraphs",
            visual = WhatsNewVisual.Icon(Icons.Filled.Mail),
            title = text("Two paragraphs"),
            body = text("The first paragraph.\nThe second paragraph."),
        )
        composeRule.setContent { WhatsNewScreen(WhatsNewFlow(pages = listOf(page), summary = null), onDismiss = {}) }
        composeRule.waitForIdle()

        val first = composeRule.onNodeWithText("The first paragraph.", useUnmergedTree = true).getBoundsInRoot()
        val second = composeRule.onNodeWithText("The second paragraph.", useUnmergedTree = true).getBoundsInRoot()

        assertTrue("${second.top} under ${first.bottom}", second.top - first.bottom >= 8.dp)
    }
}
