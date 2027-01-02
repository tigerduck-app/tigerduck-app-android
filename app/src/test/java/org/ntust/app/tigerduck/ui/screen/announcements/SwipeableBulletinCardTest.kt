package org.ntust.app.tigerduck.ui.screen.announcements

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.network.model.BulletinSummary
import org.ntust.app.tigerduck.ui.component.PAST_HALF_WAY
import org.ntust.app.tigerduck.ui.component.SHORT_OF_HALF_WAY
import org.ntust.app.tigerduck.ui.component.swipeAcross
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A bulletin's card, swiped to the right as School Mail's rows are to mark it read or unread. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SwipeableBulletinCardTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var isRead by mutableStateOf(false)
    private var opened = 0
    private var toggles = 0

    private fun show(read: Boolean = false) {
        isRead = read
        composeRule.setContent {
            SwipeableBulletinCard(
                item = BulletinSummary(
                    id = 1, externalId = "e1", title = "Library hours", titleClean = null, canonicalOrg = null,
                    importance = null, summary = null, sourceUrl = null, postedAt = "2026-10-01T00:00:00Z",
                ),
                taxonomy = null,
                isRead = isRead,
                onClick = { opened++ },
                onToggleRead = { toggles++; isRead = !isRead },
            )
        }
    }

    private fun card() = composeRule.onNodeWithText("Library hours")
    private fun left() = card().fetchSemanticsNode().boundsInRoot.left

    @Test
    fun `a swipe to the right marks it read, and one on a read bulletin unread again`() {
        show()

        card().performTouchInput { swipeRight() }
        composeRule.waitForIdle()
        assertTrue(isRead)

        card().performTouchInput { swipeRight() }
        composeRule.waitForIdle()
        assertEquals(false, isRead)
        assertEquals(2, toggles)
        assertEquals("a swipe opened the bulletin", 0, opened)
    }

    @Test
    fun `a swipe to the left does nothing, and does not move the card`() {
        show()
        val before = left()

        card().performTouchInput { down(centerRight); moveBy(Offset(-200f, 0f)) }
        composeRule.waitForIdle()
        assertEquals(before, left())
        card().performTouchInput { up() }
        card().performTouchInput { swipeLeft() }
        composeRule.waitForIdle()

        assertEquals(0, toggles)
    }

    @Test
    fun `the swipe runs half way across`() {
        show()

        card().swipeAcross(SHORT_OF_HALF_WAY)
        composeRule.waitForIdle()
        assertEquals(0, toggles)
        card().swipeAcross(PAST_HALF_WAY)
        composeRule.waitForIdle()
        assertEquals(1, toggles)
    }

    @Test
    fun `a short swipe springs back`() {
        show()
        val before = left()

        card().performTouchInput { down(center); moveBy(Offset(60f, 0f)); up() }
        composeRule.waitForIdle()

        assertEquals(0, toggles)
        assertEquals(before, left())
    }

    @Test
    fun `TalkBack has the same action, named for what it does`() {
        show()
        fun action() = card().fetchSemanticsNode().config[SemanticsActions.CustomActions].single()

        assertEquals(composeRule.activity.getString(R.string.bulletin_mark_as_read_action), action().label)
        composeRule.runOnIdle { action().action() }
        composeRule.waitForIdle()
        assertEquals(composeRule.activity.getString(R.string.bulletin_mark_as_unread_action), action().label)
        assertEquals(1, toggles)
    }

    @Test
    fun `TalkBack says the card is unread, and nothing of it once read`() {
        show()
        val unread = hasContentDescription(composeRule.activity.getString(R.string.bulletin_unread_dot_label))

        card().assert(unread)
        composeRule.runOnIdle { isRead = true }
        card().assert(!unread)
    }
}
