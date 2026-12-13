package org.ntust.app.tigerduck.ui.screen.mail

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.mail.MarkFlag
import org.ntust.app.tigerduck.ui.screen.mail.SchoolMailMessageViewModel.ViewMode
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The message's ⋮ (#860): Flag or Unflag after the read toggle, only for a folder that keeps `\Flagged`. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MailMessageMenuTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun text(@StringRes id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private val toggled = mutableListOf<MarkFlag>()

    private fun show(flagged: Boolean?, onMove: (() -> Unit)? = {}) = composeRule.setContent {
        Column {
            MessageMenuItems(
                mode = ViewMode.PLAIN,
                textZoom = 100,
                onTextZoom = {},
                canFormat = false,
                offersLightMode = false,
                viewInLight = false,
                onMode = {},
                onViewInLight = {},
                seen = true,
                flagged = flagged,
                onToggle = { toggled += it },
                onMove = onMove,
                onDelete = {},
            )
        }
    }

    @Test
    fun `a mail not flagged offers Flag, and a flagged one Unflag`() {
        show(flagged = false)
        composeRule.onNodeWithText(text(R.string.school_mail_flag)).performClick()
        composeRule.onNodeWithText(text(R.string.school_mail_mark_unread)).performClick()

        assertEquals(listOf(MarkFlag.FLAGGED, MarkFlag.SEEN), toggled)
    }

    @Test
    fun `a flagged mail offers Unflag`() {
        show(flagged = true)
        composeRule.onNodeWithText(text(R.string.school_mail_unflag)).performClick()

        assertEquals(listOf(MarkFlag.FLAGGED), toggled)
    }

    @Test
    fun `a folder that keeps no Flagged offers neither`() {
        show(flagged = null)

        composeRule.onNodeWithText(text(R.string.school_mail_flag)).assertDoesNotExist()
        composeRule.onNodeWithText(text(R.string.school_mail_unflag)).assertDoesNotExist()
        composeRule.onNodeWithText(text(R.string.school_mail_move_to)).assertExists()
    }

    @Test
    fun `Move shows disabled while there is nowhere to move the mail`() {
        show(flagged = null, onMove = null)

        composeRule.onNodeWithText(text(R.string.school_mail_move_to)).assertIsNotEnabled()
    }
}
