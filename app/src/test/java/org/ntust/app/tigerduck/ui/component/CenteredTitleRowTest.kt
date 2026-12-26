package org.ntust.app.tigerduck.ui.component

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A sheet's title in the middle of the sheet, and never under the buttons beside it. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w411dp-h900dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CenteredTitleRowTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `a title is centered while it fits, moves when a button needs the room, and wraps past that`() {
        var title by mutableStateOf("Scan")
        composeRule.setContent {
            MaterialTheme {
                Box(Modifier.width(320.dp)) {
                    CenteredTitleRow(title, start = { Box(Modifier.size(48.dp).testTag("start")) }) { Box(Modifier.size(120.dp, 48.dp).testTag("end")) }
                }
            }
        }
        val start = composeRule.onNodeWithTag("start").getUnclippedBoundsInRoot()
        val end = composeRule.onNodeWithTag("end").getUnclippedBoundsInRoot()
        assertEquals(320f, end.right.value, 1f)
        fun at(text: String) = composeRule.runOnIdle { title = text }.let { composeRule.onNodeWithText(text).getUnclippedBoundsInRoot() }

        val short = at("Scan")
        assertEquals(160f, (short.left + short.right).value / 2, 1f)

        val moved = at("Share my table")
        assertTrue("wider than the middle has room for", (moved.right - moved.left).value > 80f)
        assertEquals("as near the middle as the end lets it", end.left.value, moved.right.value, 1f)

        val long = at("Поделиться расписанием занятий с друзьями по переписке")
        assertTrue(long.left >= start.right && long.right <= end.left)
        assertTrue("on more lines, whole", long.bottom - long.top > short.bottom - short.top)
    }
}
