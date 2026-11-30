package org.ntust.app.tigerduck.ui.component

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.ui.theme.TigerDuckAppTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The app's list row is laid out as Material's was before Material3 1.5: 16dp at the sides and
 * beside its icons, 8dp above and below, and its icons and text centered in a one- or two-line row,
 * a title on two lines included.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en-w400dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TigerDuckListItemTest {

    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun show(title: String) = composeRule.setContent {
        TigerDuckAppTheme(darkTheme = false) {
            Box(Modifier.width(360.dp).testTag("box")) {
                TigerDuckListItem(
                    headlineContent = { Text(title, Modifier.testTag("title")) },
                    supportingContent = { Text("Due: 12/1 13:00", Modifier.testTag("supporting")) },
                    leadingContent = { Box(Modifier.size(24.dp).testTag("leading")) },
                    trailingContent = { Box(Modifier.size(24.dp).testTag("trailing")) },
                    modifier = Modifier.testTag("row"),
                )
            }
        }
    }

    private fun bounds(tag: String) = composeRule.onNodeWithTag(tag, useUnmergedTree = true).getBoundsInRoot()

    private fun assertRow(height: Float) {
        val row = bounds("row")
        val leading = bounds("leading")
        val trailing = bounds("trailing")
        val title = bounds("title")
        assertEquals(height, (row.bottom - row.top).value, 0.5f)
        assertEquals(16f, (leading.left - row.left).value, 0.5f)
        assertEquals(56f, (title.left - row.left).value, 0.5f)
        assertEquals(16f, (row.right - trailing.right).value, 0.5f)
        // Centered, the icons and the text alike.
        val middle = (height - 24f) / 2
        assertEquals(middle, (leading.top - row.top).value, 0.5f)
        assertEquals(middle, (trailing.top - row.top).value, 0.5f)
        val text = (bounds("supporting").bottom - title.top).value
        assertEquals((height - text) / 2, (title.top - row.top).value, 0.5f)
    }

    @Test
    fun `a two-line row is 72dp, its icons and text centered`() {
        show("Homework 3")
        assertRow(72f)
    }

    @Test
    fun `a title on two lines keeps its icons centered and 8dp above and below`() {
        show("Homework 3\nthe long one")
        // 8dp, the title's two 24dp lines, the due date's 20dp and 8dp.
        assertRow(84f)
    }
}
