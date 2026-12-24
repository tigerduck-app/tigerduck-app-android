package org.ntust.app.tigerduck.ui.screen.coursemoodle

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.component.SYNC_STATUS_DOT_TAG
import org.ntust.app.tigerduck.ui.theme.TigerDuckAppTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * The space in a Moodle list's bar, between what is drawn and not between the boxes around it: the
 * spinner stands as far from Open in Moodle as that one's glyph stands from the three dots'.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = MoodleListPullTest.App::class, qualifiers = "w400dp-h800dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MoodleBarSpacingTest {

    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val density get() = composeRule.activity.resources.displayMetrics.density
    private fun text(id: Int) = composeRule.activity.getString(id)

    private fun show(title: String = "Grades", refreshing: Boolean = true, fontScale: Float = 1f) {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                TigerDuckAppTheme(darkTheme = false) {
                    MoodleListScaffold(
                        title = title,
                        onBack = {},
                        moodlePath = "/grade/report/user/index.php?id=1",
                        load = MoodleLoad(isRefreshing = refreshing),
                        refresh = {},
                    ) {
                        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { Box(Modifier.fillMaxWidth().height(2000.dp)) }
                    }
                }
            }
        }
        composeRule.mainClock.advanceTimeBy(100)
    }

    /** The left and right edge, in dp, of what is drawn within [area] of the screen; null for nothing. */
    private fun inkWithin(pixels: PixelMap, area: Rect): ClosedFloatingPointRange<Float>? {
        val left = area.left.toInt().coerceAtLeast(0)
        val right = area.right.toInt().coerceAtMost(pixels.width)
        val page = pixels[left, area.top.toInt()]
        val columns = (left until right).filter { x ->
            (area.top.toInt() until area.bottom.toInt()).any { y ->
                val p = pixels[x, y]
                abs(p.red - page.red) + abs(p.green - page.green) + abs(p.blue - page.blue) > 0.3f
            }
        }
        return if (columns.isEmpty()) null else columns.first() / density..(columns.last() + 1) / density
    }

    private fun glyph(description: Int): ClosedFloatingPointRange<Float> = inkWithin(
        composeRule.onRoot().captureToImage().toPixelMap(),
        composeRule.onNodeWithContentDescription(text(description)).fetchSemanticsNode().boundsInRoot,
    )!!

    /** What the dot draws, anywhere between the title and Open in Moodle's glyph, through a turn of the spinner. */
    private fun mark(): ClosedFloatingPointRange<Float> {
        val slot = composeRule.onNodeWithTag(SYNC_STATUS_DOT_TAG).fetchSemanticsNode().boundsInRoot
        val around = slot.copy(left = slot.left - 8 * density, right = glyph(R.string.action_open_in_moodle).start * density - 1f)
        val frames = (1..40).mapNotNull {
            composeRule.mainClock.advanceTimeByFrame()
            inkWithin(composeRule.onRoot().captureToImage().toPixelMap(), around)
        }
        return frames.minOf { it.start }..frames.maxOf { it.endInclusive }
    }

    @Test
    fun `the spinner is as far from Open in Moodle as that is from the menu`() {
        show()
        val spinner = mark()
        val open = glyph(R.string.action_open_in_moodle)
        val menu = glyph(R.string.action_more_actions)

        assertEquals("the spinner whole", 12f, spinner.endInclusive - spinner.start, 0.7f)
        assertEquals(menu.start - open.endInclusive, open.start - spinner.endInclusive, 0.7f)
    }

    @Test
    fun `the pull's ring closes around the spinner's center, whole and clear of its neighbor`() {
        show(refreshing = false)
        composeRule.onRoot().performTouchInput {
            down(Offset(centerX, 200f * this@MoodleBarSpacingTest.density))
            repeat(20) { moveBy(Offset(0f, 20f * this@MoodleBarSpacingTest.density), delayMillis = 16) }
        }
        val ring = mark()
        val open = glyph(R.string.action_open_in_moodle)
        assertEquals("the ring whole", 22f, ring.endInclusive - ring.start, 0.7f)
        assertTrue("clear of the next icon: $ring, $open", open.start - ring.endInclusive > 16f)

        val slot = composeRule.onNodeWithTag(SYNC_STATUS_DOT_TAG).fetchSemanticsNode().boundsInRoot
        assertEquals("no sideways jump to the spinner", slot.center.x / density, (ring.start + ring.endInclusive) / 2, 0.4f)
    }

    @Test
    fun `a long title at the largest text ends before the dot`() {
        show(title = "Course materials of a very long name indeed", fontScale = 2f)
        val title = composeRule.onNodeWithText("Course materials of a very long name indeed").fetchSemanticsNode().boundsInRoot
        val slot = composeRule.onNodeWithTag(SYNC_STATUS_DOT_TAG).fetchSemanticsNode().boundsInRoot
        assertTrue("$title, $slot", title.right <= slot.left)
        assertTrue("the title keeps room to read: ${title.width / density}", title.width / density > 120f)
    }
}
