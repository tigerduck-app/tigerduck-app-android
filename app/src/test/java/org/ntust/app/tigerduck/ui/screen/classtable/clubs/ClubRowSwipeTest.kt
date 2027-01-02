package org.ntust.app.tigerduck.ui.screen.classtable.clubs

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.clubs.ClubCard
import org.ntust.app.tigerduck.ui.component.PAST_HALF_WAY
import org.ntust.app.tigerduck.ui.component.SHORT_OF_HALF_WAY
import org.ntust.app.tigerduck.ui.component.swipeAcross
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A subscribed club's row, swiped half way across to unsubscribe, which subscribing again undoes. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ClubRowSwipeTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `a swipe to the left unsubscribes half way across, and TalkBack offers the same`() {
        val done = mutableListOf<Int>()
        composeRule.setContent {
            SubscribedClubs(
                clubs = listOf(ClubCard(9001, "Chess", null, null, null), ClubCard(9002, "Hiking", null, null, null)),
                name = { it.name }, color = { 0 }, onReorder = { _, _ -> }, onUnsubscribe = { done += it.id }, onPickColor = {},
            )
        }
        val row = composeRule.onNodeWithText("Hiking")

        row.swipeAcross(-SHORT_OF_HALF_WAY)
        composeRule.waitForIdle()
        assertEquals(emptyList<Int>(), done)
        row.swipeAcross(-PAST_HALF_WAY)
        composeRule.waitForIdle()
        assertEquals(listOf(9002), done)
        assertEquals(
            listOf(R.string.class_table_club_unsubscribe_action, R.string.desktop_settings_sidebar_move_up).map { composeRule.activity.getString(it) },
            row.fetchSemanticsNode().config[SemanticsActions.CustomActions].map { it.label },
        )
    }
}
