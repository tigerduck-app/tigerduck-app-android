package org.ntust.app.tigerduck.ui.component

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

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

    private companion object {
        const val FIELD = "field"
    }
}
