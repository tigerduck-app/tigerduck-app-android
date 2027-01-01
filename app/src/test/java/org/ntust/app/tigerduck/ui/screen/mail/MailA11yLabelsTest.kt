package org.ntust.app.tigerduck.ui.screen.mail

import org.junit.Assert.assertTrue
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.foundation.layout.Column
import android.app.Application
import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.component.PageMenuButton
import org.ntust.app.tigerduck.ui.theme.DarkColorScheme
import org.ntust.app.tigerduck.ui.theme.LightColorScheme
import org.ntust.app.tigerduck.mail.mailSummary
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What TalkBack is told about a mail's attachments and the message's ⋮ button. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MailA11yLabelsTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun text(@StringRes id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test
    fun `a mail with attachments says so on its card`() {
        composeRule.setContent {
            MailCard(mailSummary(1, hasAttachments = true), mailDomain = "mail.ntust.edu.tw", onClick = {})
        }

        composeRule
            .onNodeWithContentDescription(text(R.string.school_mail_attachments), useUnmergedTree = true)
            .assertExists()
    }

    @Test
    fun `the message's more button is named for all its actions`() {
        composeRule.setContent { PageMenuButton(messageMenu {}) }

        composeRule
            .onNodeWithContentDescription(text(R.string.school_mail_message_actions))
            .assertHasClickAction()
        composeRule.onNodeWithContentDescription(text(R.string.school_mail_view_mode)).assertDoesNotExist()
    }

    @Test
    fun `an unread mail says so on its card, and a read one does not`() {
        composeRule.setContent {
            Column {
                MailCard(mailSummary(1, subject = "new"), mailDomain = "mail.ntust.edu.tw", onClick = {})
                MailCard(mailSummary(2, subject = "old", seen = true), mailDomain = "mail.ntust.edu.tw", onClick = {})
            }
        }

        composeRule.onNodeWithText("new").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text(R.string.bulletin_unread_dot_label)))
        composeRule.onNodeWithText("old").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
    }

    @Test
    fun `the orange text that warns reads at 4,5 to 1 on a card's badge and on a dialog`() {
        for (dark in listOf(false, true)) {
            val scheme = if (dark) DarkColorScheme else LightColorScheme
            val badge = MailOrange.copy(alpha = 0.18f).compositeOver(scheme.surfaceVariant)
            for (behind in listOf(badge, MailOrange.copy(alpha = 0.18f).compositeOver(scheme.background), scheme.surface, scheme.surfaceVariant)) {
                val (light, deep) = listOf(mailWarningText(dark), behind).map { it.luminance() }.sortedDescending()
                val ratio = (light + 0.05f) / (deep + 0.05f)
                assertTrue("dark $dark on $behind: $ratio", ratio >= 4.5f)
            }
        }
    }
}
