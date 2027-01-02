package org.ntust.app.tigerduck.ui.screen.inbox

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.inbox.InboxContent
import org.ntust.app.tigerduck.inbox.InboxItem
import org.ntust.app.tigerduck.ui.component.PAST_HALF_WAY
import org.ntust.app.tigerduck.ui.component.SHORT_OF_HALF_WAY
import org.ntust.app.tigerduck.ui.component.swipeAcross
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A notification's card, swiped half way across to mark it read or unread. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class InboxRowSwipeTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `a swipe to the right marks it read half way across`() {
        val done = mutableListOf<String>()
        composeRule.setContent {
            InboxRow(InboxItem(InboxContent.Announcement(1), "Room moved", atMs = 0), null, onOpen = { done += "open" }, onToggleRead = { done += "read" })
        }
        val row = composeRule.onNodeWithText("Room moved")

        row.swipeAcross(SHORT_OF_HALF_WAY)
        composeRule.waitForIdle()
        assertEquals(emptyList<String>(), done)
        row.swipeAcross(PAST_HALF_WAY)
        composeRule.waitForIdle()
        assertEquals(listOf("read"), done)
    }
}
