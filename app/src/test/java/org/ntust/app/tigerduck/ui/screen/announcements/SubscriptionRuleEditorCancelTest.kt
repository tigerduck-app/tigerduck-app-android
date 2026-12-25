package org.ntust.app.tigerduck.ui.screen.announcements

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.network.model.SubscriptionRule
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The rule editor leaves by Cancel, not by a way back that would read as keeping the changes. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SubscriptionRuleEditorCancelTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()
    private fun text(id: Int) = composeRule.activity.getString(id)

    @Test
    fun `Cancel closes the editor and saves nothing`() {
        composeRule.setContent {
            SubscriptionRuleEditorScreen(
                initial = SubscriptionRule(name = "Lectures"), isNew = false, taxonomy = null,
                onDone = { calls += "done" }, onDelete = null, onCancel = { calls += "cancel" },
            )
        }
        composeRule.onNodeWithContentDescription(text(R.string.action_back)).assertDoesNotExist()
        composeRule.onNodeWithText(text(R.string.action_cancel)).performClick()
        assertEquals(listOf("cancel"), calls)
    }
}
