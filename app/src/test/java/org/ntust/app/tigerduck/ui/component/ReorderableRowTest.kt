package org.ntust.app.tigerduck.ui.component

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A row's items change places by a hold and a drag, wherever above or below the row the finger goes (#1040, #1056). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h800dp-mdpi")
class ReorderableRowTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var ids by mutableStateOf(listOf("a", "b", "c", "d", "e", "f"))
    private val reorders = mutableListOf<List<String>>()
    private val taps = mutableListOf<String>()
    private val scroll = ScrollState(0)

    /** Items 100 px wide in a 400 px row: "a" spans 16..116, "b" 124..224. */
    private fun show(direction: LayoutDirection = LayoutDirection.Ltr) = composeRule.setContent {
        CompositionLocalProvider(LocalLayoutDirection provides direction) {
            ReorderableRow(
                ids = ids,
                onReorder = { ids = it; reorders += it },
                modifier = Modifier.width(400.dp).testTag("row"),
                scroll = scroll,
                haptic = {},
            ) { id, _, moves ->
                Box(Modifier.size(100.dp, 40.dp).testTag(id).semantics { customActions = moves }.clickable { taps += id })
            }
        }
    }

    private fun touch(block: TouchInjectionScope.() -> Unit) {
        composeRule.onNodeWithTag("row").performTouchInput(block)
        composeRule.waitForIdle()
    }

    private fun hold(at: Offset) {
        composeRule.onNodeWithTag("row").performTouchInput { down(at) }
        composeRule.mainClock.advanceTimeBy(1_000)
    }

    @Test
    fun `a held item moves past the others, and taps nothing as it is let go`() {
        show()
        hold(Offset(60f, 20f))
        touch {
            repeat(12) { moveBy(Offset(15f, 0f)) }
            up()
        }
        assertEquals(listOf(listOf("b", "c", "a", "d", "e", "f")), reorders)
        assertTrue(taps.isEmpty())
    }

    @Test
    fun `items that go while one is held end the drag, and change no order`() {
        show()
        hold(Offset(60f, 20f))
        touch { repeat(12) { moveBy(Offset(15f, 0f)) } }
        ids = listOf("a", "b", "d", "e")
        composeRule.waitForIdle()
        touch { up() }

        assertTrue(reorders.isEmpty())
        assertEquals(listOf("a", "b", "d", "e"), ids)
    }

    @Test
    fun `a finger far below the row still drags it`() {
        show()
        hold(Offset(60f, 20f))
        touch {
            moveBy(Offset(0f, 500f))
            repeat(8) { moveBy(Offset(15f, 0f)) }
            up()
        }
        assertEquals(listOf("b", "a", "c", "d", "e", "f"), ids)
    }

    @Test
    fun `right to left it follows the finger too`() {
        show(LayoutDirection.Rtl)
        hold(Offset(340f, 20f))
        touch {
            repeat(8) { moveBy(Offset(-15f, 0f)) }
            up()
        }
        assertEquals(listOf("b", "a", "c", "d", "e", "f"), ids)
    }

    @Test
    fun `a hold let go where it was and a drag the system cancels change nothing`() {
        show()
        hold(Offset(60f, 20f))
        touch {
            up()
        }
        hold(Offset(60f, 20f))
        touch {
            repeat(12) { moveBy(Offset(15f, 0f)) }
            cancel()
        }
        assertTrue(reorders.isEmpty())
        assertTrue(taps.isEmpty())
    }

    @Test
    fun `held past the edge, the row scrolls under it to its last place`() {
        show()
        composeRule.mainClock.autoAdvance = false
        hold(Offset(60f, 20f))
        composeRule.onNodeWithTag("row").performTouchInput {
            repeat(12) { moveBy(Offset(28f, 0f)) }
        }
        composeRule.mainClock.advanceTimeBy(5_000)
        composeRule.onNodeWithTag("row").performTouchInput { up() }
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()

        assertEquals(listOf("b", "c", "d", "e", "f", "a"), ids)
        assertEquals(scroll.maxValue, scroll.value)
    }

    @Test
    fun `a quick swipe scrolls the row, and TalkBack is offered the moves`() {
        show()
        touch {
            down(Offset(300f, 20f))
            repeat(5) { moveBy(Offset(-30f, 0f)) }
            up()
        }
        assertTrue(scroll.value > 0)
        assertTrue(reorders.isEmpty())

        val actions = composeRule.onNodeWithTag("a").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals("the first has one way to go", 1, actions.size)
        composeRule.runOnIdle { actions.single().action() }
        assertEquals(listOf("b", "a", "c", "d", "e", "f"), ids)
    }
}
