package org.ntust.app.tigerduck.ui.screen.announcements

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.component.listTopAnchor
import org.ntust.app.tigerduck.ui.screen.announcements.AnnouncementsViewModel.LoadState
import org.ntust.app.tigerduck.ui.screen.announcements.AnnouncementsViewModel.State
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The end of the bulletin list: what a scroll to it asks for, and what it offers where there is nothing to scroll. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class BulletinListEndTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val bulletins = mutableStateOf((1..3).toList())
    private val list = LazyListState()
    private val scrolledTo = mutableListOf<Int>()

    /** Five rows high. */
    private fun show() {
        composeRule.setContent {
            LazyColumn(Modifier.height(500.dp), list) {
                listTopAnchor()
                items(bulletins.value, key = { it }) { Box(Modifier.fillMaxWidth().height(100.dp)) }
            }
            LaunchedEffect(Unit) { list.scrolledOnTo().collect { scrolledTo += it } }
        }
        composeRule.waitForIdle()
    }

    private fun scroll(rows: Int) {
        composeRule.runOnIdle { val _ = runBlocking { list.scrollBy(with(composeRule.density) { (rows * 100).dp.toPx() }) } }
        composeRule.waitForIdle()
    }

    private fun shows(rows: IntRange) {
        bulletins.value = rows.toList()
        composeRule.waitForIdle()
    }

    @Test
    fun `a row that comes in on screen is no scroll, in a short list or at the end of a long one`() {
        show()
        shows(1..4)
        assertEquals(emptyList<Int>(), scrolledTo)

        shows(1..8)
        scroll(rows = 3)
        assertEquals(listOf(8), scrolledTo)
        // Rows of a page that lands under it.
        shows(1..20)
        assertEquals(listOf(8), scrolledTo)

        scroll(rows = 2)
        assertEquals(listOf(8, 10), scrolledTo)
    }

    @Test
    fun `the way back up, or to the top of a shorter list, asks for nothing`() {
        show()
        shows(1..20)
        scroll(rows = 10)
        scrolledTo.clear()

        scroll(rows = -2)
        shows(1..6)
        composeRule.runOnIdle { runBlocking { list.scrollToItem(0) } }
        composeRule.waitForIdle()

        assertEquals(emptyList<Int>(), scrolledTo)
    }

    private val pressed = mutableListOf<String>()

    private fun end(state: State) = composeRule.setContent {
        LazyColumn { bulletinListEnd(state, onRetry = { pressed += "retry" }, onLoadMore = { pressed += "on" }) }
    }

    private fun text(id: Int) = composeRule.onNodeWithText(composeRule.activity.getString(id))

    private val searched = State(searchText = "Rare", loadState = LoadState.Loaded, hasMore = true)

    @Test
    fun `an older page that failed has its Retry beside the matches there are`() {
        end(searched.copy(olderFailed = true))
        text(R.string.bulletin_load_failed_title).assertExists()
        text(R.string.action_continue).assertDoesNotExist()

        text(R.string.action_retry).performClick()
        assertEquals(listOf("retry"), pressed)
    }

    @Test
    fun `a search that rests goes on from its end`() {
        end(searched)
        text(R.string.action_continue).performClick()
        assertEquals(listOf("on"), pressed)
    }

    @Test
    fun `a search that rests with no match goes on from there`() {
        composeRule.setContent {
            LazyColumn {
                bulletinPlaceholderRow(BulletinPlaceholder.EMPTY, searched, { Modifier }, onRetry = {}, onSignIn = {}, onLoadMore = { pressed += "on" })
            }
        }
        text(R.string.action_continue).performClick()
        assertEquals(listOf("on"), pressed)
    }

    /** Withdrawn bulletins left out, or a tablet's height, can leave nothing to scroll. */
    @Test
    fun `a list too short to scroll goes on from its end too`() {
        end(searched.copy(searchText = ""))
        text(R.string.action_continue).performClick()
        assertEquals(listOf("on"), pressed)
    }

    @Test
    fun `with no older page, or one on its way, there is nothing to go on to`() {
        assertEquals(false, searched.copy(hasMore = false).canGoOn)
        assertEquals(false, searched.copy(isPaginating = true).canGoOn)
    }
}
