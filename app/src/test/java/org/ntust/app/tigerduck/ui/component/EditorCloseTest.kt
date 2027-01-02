package org.ntust.app.tigerduck.ui.component

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.navigation.LeaveGuard
import org.ntust.app.tigerduck.ui.navigation.LocalLeaveGuard
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Leaving an editor: at once without changes, and with them only once they are discarded, as iOS's EditorCancelButton. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class EditorCloseTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private var hasChanges by mutableStateOf(false)
    private val guard = LeaveGuard()
    private val calls = mutableListOf<String>()

    private fun text(id: Int) = rule.activity.getString(id)

    @Before
    fun setUp() = rule.setContent {
        MaterialTheme {
            // The page's own Back, under the editor's, as the bulletin rules' page has.
            BackHandler { calls += "page back" }
            CompositionLocalProvider(LocalLeaveGuard provides guard) {
                val close = rememberEditorClose(hasChanges) { calls += "closed" }
                TextButton(onClick = close) { Text("Cancel it") }
            }
        }
    }

    private fun change() {
        hasChanges = true
        rule.waitForIdle()
    }

    private fun tap(label: String) {
        rule.onNodeWithText(label).performClick()
        rule.waitForIdle()
    }

    private fun back() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    private fun isAsked(): Boolean = runCatching { rule.onNodeWithText(text(R.string.action_keep_editing)).assertExists() }.isSuccess

    @Test
    fun `without changes Cancel closes at once and Back is the page's`() {
        tap("Cancel it")
        back()
        guard.leave { calls += "moved" }

        assertEquals(listOf("closed", "page back", "moved"), calls)
        assertEquals(false, isAsked())
    }

    @Test
    fun `with changes Cancel asks, and only Discard changes closes`() {
        change()
        tap("Cancel it")
        assertEquals(true, isAsked())
        tap(text(R.string.action_keep_editing))
        assertEquals(false, isAsked())
        assertEquals(emptyList<String>(), calls)

        tap("Cancel it")
        tap(text(R.string.action_discard_changes))
        assertEquals(listOf("closed"), calls)
        assertEquals(false, isAsked())
    }

    @Test
    fun `with changes Back asks too, and is the page's again once they are discarded`() {
        change()
        back()
        assertEquals(true, isAsked())
        assertEquals(emptyList<String>(), calls)

        tap(text(R.string.action_discard_changes))
        back()
        assertEquals(listOf("closed", "page back"), calls)
    }

    @Test
    fun `a tab or a link waits for the answer, and goes only when the changes are discarded`() {
        change()
        rule.runOnIdle { guard.leave { calls += "first tab" } }
        rule.waitForIdle()
        tap(text(R.string.action_keep_editing))
        assertEquals(emptyList<String>(), calls)

        rule.runOnIdle { guard.leave { calls += "second tab" } }
        rule.waitForIdle()
        tap(text(R.string.action_discard_changes))
        // Closed first: a link's page may only go over this one, which Back would bring back as it was.
        assertEquals(listOf("closed", "second tab"), calls)
    }

    @Test
    fun `a tab asked for before Keep editing is forgotten, and a later Cancel only closes`() {
        change()
        rule.runOnIdle { guard.leave { calls += "tab" } }
        rule.waitForIdle()
        tap(text(R.string.action_keep_editing))

        tap("Cancel it")
        tap(text(R.string.action_discard_changes))
        assertEquals(listOf("closed"), calls)
    }
}
