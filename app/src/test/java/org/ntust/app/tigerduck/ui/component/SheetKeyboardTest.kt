package org.ntust.app.tigerduck.ui.component

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.TextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/**
 * A search field in a sheet brings the sheet up in full as it takes the keyboard: at half height
 * the keyboard would cover the field's results.
 */
@RunWith(RobolectricTestRunner::class)
// A plain Application: the real one is a Hilt app these tests do not need.
@Config(application = Application::class)
class SheetKeyboardTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var state: DetentSheetState

    private fun show() {
        composeRule.setContent {
            state = rememberDetentSheetState()
            Box(Modifier.fillMaxWidth().height(891.dp)) {
                DetentSheetLayer(
                    state = state,
                    onDismissed = {},
                    halfHeight = true,
                    fillHeight = true,
                    openAt = null,
                    containerColor = Color.White,
                ) {
                    var text by remember { mutableStateOf("") }
                    TextField(text, { text = it }, Modifier.then(rememberExpandOnKeyboard(state)).testTag(FIELD))
                }
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun `the sheet opens at half height, and comes up in full as its field takes the keyboard`() {
        show()
        assertEquals(DetentSheetValue.Half, state.currentValue)

        composeRule.onNodeWithTag(FIELD).performClick()
        composeRule.waitForIdle()

        assertEquals(DetentSheetValue.Full, state.currentValue)
    }

    /** A sheet in a window of its own, as the app shows them, its field the window's whole width. */
    private fun showInWindow(onDismissed: () -> Unit = {}) {
        composeRule.setContent {
            state = rememberDetentSheetState()
            DetentSheet(onDismissed = onDismissed, state = state, halfHeight = true) {
                var text by remember { mutableStateOf("") }
                Box(Modifier.fillMaxSize()) {
                    TextField(text, { text = it }, Modifier.then(rememberExpandOnKeyboard(state)).testTag(FIELD))
                }
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun `a keyboard put away while the sheet comes up for it leaves the sheet coming up in full`() {
        showInWindow()
        assertEquals(DetentSheetValue.Half, state.currentValue)

        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithTag(FIELD).performClick()
        composeRule.mainClock.advanceTimeByFrame()
        // The keyboard comes up as the field takes focus, and Back puts it away while the sheet still rises.
        keyboard(visible = true)
        composeRule.mainClock.advanceTimeBy(100)
        keyboard(visible = false)
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()

        val half = state.draggable.anchors.positionOf(DetentSheetValue.Half)
        val full = state.draggable.anchors.positionOf(DetentSheetValue.Full)
        assertEquals("the sheet stopped between its heights, half at $half", full, state.offset, 0.5f)
        assertEquals(DetentSheetValue.Full, state.currentValue)
    }

    @Test
    fun `a keyboard slow to come up after a tap outside leaves the sheet closing`() {
        var dismissed = 0
        showInWindow(onDismissed = { dismissed++ })

        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithTag(FIELD).performClick()
        composeRule.mainClock.advanceTimeBy(50)
        // A tap on the scrim above the sheet closes it, and only then does the keyboard come up.
        composeRule.onNode(hasContentDescription(closeLabel) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        composeRule.mainClock.advanceTimeBy(50)
        keyboard(visible = true)
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()

        assertEquals("the keyboard called the closing sheet back up", 1, dismissed)
    }

    private val closeLabel: String get() = RuntimeEnvironment.getApplication().getString(R.string.action_close)

    /** The keyboard over the sheet's window, [visible] or put away, as the system tells the window. */
    private fun keyboard(visible: Boolean) {
        val window = checkNotNull(ShadowDialog.getLatestDialog()?.window) { "the sheet has no window" }
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, if (visible) window.decorView.height / 2 else 0))
            .setVisible(WindowInsetsCompat.Type.ime(), visible)
            .build()
        composeRule.runOnUiThread { ViewCompat.dispatchApplyWindowInsets(window.decorView, insets) }
        composeRule.mainClock.advanceTimeByFrame()
    }

    private companion object {
        const val FIELD = "field"
    }
}
