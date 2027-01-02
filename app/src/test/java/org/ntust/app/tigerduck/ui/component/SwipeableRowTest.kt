package org.ntust.app.tigerduck.ui.component

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** How far a row's swipe goes before it runs, as iOS's RowSwipeScreenTests: half way, or to the edge for what is hard to undo. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SwipeableRowTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val runs = mutableListOf<String>()

    private fun easy(name: String) = RowSwipe(Icons.Filled.Visibility, name, Color.Gray) { runs += name }
    private fun hard(name: String) = RowSwipe.delete(name, Color.Red) { runs += name }

    private fun show(leading: RowSwipe?, trailing: RowSwipe?, direction: LayoutDirection = LayoutDirection.Ltr) = composeRule.setContent {
        CompositionLocalProvider(LocalLayoutDirection provides direction) {
            SwipeableRow(key = 1, leading = leading, trailing = trailing) { Text("Row", Modifier.fillMaxWidth().height(60.dp)) }
        }
    }

    private val row get() = composeRule.onNodeWithText("Row")
    private fun left() = row.fetchSemanticsNode().positionInRoot.x

    private fun swiped(share: Float): List<String> {
        runs.clear()
        row.swipeAcross(share)
        composeRule.waitForIdle()
        assertEquals("the row is not back in place", 0f, left())
        return runs.toList()
    }

    @Test
    fun `what is easy to undo runs half way across, and what is hard to undo only near the edge`() {
        val easy = easy("easy")
        val hard = hard("hard")

        assertEquals(listOf(false, true, true), listOf(190f, 200f, 400f).map { easy.runs(it, 400) })
        assertEquals(listOf(false, false, true), listOf(200f, 290f, 300f).map { hard.runs(it, 400) })
        assertTrue("toward the start as toward the end", hard.runs(-300f, 400) && easy.runs(-200f, 400))
        assertFalse("before the row is measured", easy.runs(0f, 0) || hard.runs(5f, 0))
    }

    @Test
    fun `a delete is the outlined trash can, hard to undo unless told otherwise`() {
        assertEquals(Icons.Outlined.Delete, hard("x").icon)
        assertTrue(hard("x").isHardToUndo)
        assertFalse(RowSwipe.delete("x", Color.Red, isHardToUndo = false) {}.isHardToUndo)
    }

    @Test
    fun `each side runs its own swipe at its own distance`() {
        show(easy("easy"), hard("hard"))

        assertEquals(emptyList<String>(), swiped(SHORT_OF_HALF_WAY))
        assertEquals(listOf("easy"), swiped(PAST_HALF_WAY))
        assertEquals(emptyList<String>(), swiped(-PAST_HALF_WAY))
        assertEquals(listOf("hard"), swiped(-TO_THE_EDGE))
    }

    @Test
    fun `going back before letting go takes the swipe back`() {
        show(easy("easy"), hard("hard"))

        row.performTouchInput {
            dragAcross(-TO_THE_EDGE)
            repeat(5) { moveBy(Offset(width * 0.05f, 0f)) }
            up()
        }
        composeRule.waitForIdle()

        assertEquals(emptyList<String>(), runs)
        assertEquals(0f, left())
    }

    @Test
    fun `a fling over a short way runs nothing`() {
        show(easy("easy"), hard("hard"))

        row.performTouchInput { swipe(centerRight, centerRight - Offset(width * 0.4f, 0f), durationMillis = 30) }
        row.performTouchInput { swipe(centerLeft, centerLeft + Offset(width * 0.4f, 0f), durationMillis = 30) }
        composeRule.waitForIdle()

        assertEquals(emptyList<String>(), runs)
    }

    @Test
    fun `the row follows the finger over the side's icon, and not to a side with nothing`() {
        show(null, hard("hard"))

        row.performTouchInput { dragAcross(-0.5f) }
        composeRule.waitForIdle()
        assertEquals(-composeRule.activity.window.decorView.width * 0.5f, left(), 1f)
        composeRule.onNodeWithContentDescription("hard").assertExists()
        row.performTouchInput { up() }
        composeRule.waitForIdle()

        row.performTouchInput { dragAcross(PAST_HALF_WAY) }
        composeRule.waitForIdle()
        assertEquals(0f, left())
        row.performTouchInput { up() }
        composeRule.waitForIdle()
        assertEquals(emptyList<String>(), runs)
    }

    @Test
    fun `right to left the sides are mirrored, and the row still follows the finger`() {
        show(easy("easy"), hard("hard"), LayoutDirection.Rtl)

        row.performTouchInput { dragAcross(0.5f) }
        composeRule.waitForIdle()
        assertEquals(composeRule.activity.window.decorView.width * 0.5f, left(), 1f)
        row.performTouchInput { up() }
        composeRule.waitForIdle()
        assertEquals(emptyList<String>(), runs)

        assertEquals(listOf("hard"), swiped(TO_THE_EDGE))
        assertEquals(listOf("easy"), swiped(-PAST_HALF_WAY))
    }

    @Test
    fun `no screen draws a delete as anything but the outlined trash can`() {
        val others = Regex("""Icons\.(Filled|Default|Rounded|Sharp)\.Delete\b|\bRemoveCircleOutline\b""")
        val files = File("src/main/java").walkTopDown().filter { it.extension == "kt" }.toList()
        assertTrue("no sources found", files.isNotEmpty())

        assertEquals(emptyList<String>(), files.filter { others.containsMatchIn(it.readText()) }.map { it.name })
    }
}
