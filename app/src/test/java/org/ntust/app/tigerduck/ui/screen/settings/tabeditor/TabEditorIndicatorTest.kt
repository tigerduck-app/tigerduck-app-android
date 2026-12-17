package org.ntust.app.tigerduck.ui.screen.settings.tabeditor

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.model.AppFeature.CALENDAR
import org.ntust.app.tigerduck.data.model.AppFeature.CLASS_TABLE
import org.ntust.app.tigerduck.data.model.AppFeature.HOME
import org.ntust.app.tigerduck.data.model.AppFeature.LIBRARY
import org.ntust.app.tigerduck.data.model.AppFeature.SCHOOL_MAIL
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The bar's selected indicator in the tab editor, read back from pixels: a tab a tap selected shows
 * it; the place a drag would land on has its frame alone, with no indicator under its icon.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w411dp-h891dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TabEditorIndicatorTest {

    @get:Rule
    val rule = createComposeRule()

    private var edit by mutableStateOf(TabBarEdit(listOf(HOME, CLASS_TABLE, SCHOOL_MAIL, LIBRARY)))

    private fun show() {
        rule.setContent {
            // The indicator in a green nothing else on the bar is drawn in, on a white bar.
            MaterialTheme(colorScheme = lightColorScheme(surface = Color.White, surfaceContainer = Color.White, secondaryContainer = INDICATOR)) {
                TabBarEditor(edit = edit, onEdit = { edit = it }, onHaptic = {}, onBack = {}, showExample = false)
            }
        }
    }

    private fun boundsOf(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    /** How many of [tag]'s pixels are the indicator's green, also as faint as a lifted feature's place is drawn. */
    private fun indicatorPixels(tag: String): Int {
        val pixels = rule.onNodeWithTag(tag).captureToImage().toPixelMap()
        return (0 until pixels.width).sumOf { x ->
            (0 until pixels.height).count { y -> pixels[x, y].let { it.green - maxOf(it.red, it.blue) > 0.2f } }
        }
    }

    @Test
    fun aTabATapSelectedShowsTheIndicator() {
        show()

        rule.onNodeWithTag(BAR_TAG + HOME.id).performClick()
        rule.waitForIdle()

        assertTrue(indicatorPixels(BAR_TAG + HOME.id) > 100)
    }

    @Test
    fun thePlaceADragWouldLandOnShowsNoIndicator() {
        show()
        val start = boundsOf(TILE_TAG + CALENDAR.id)
        val to = boundsOf(BAR_TAG + SCHOOL_MAIL.id).center

        // Calendar's tile held over Mail: Calendar shows in Mail's place, the lifted tile docked above the bar.
        rule.onNodeWithTag(TILE_TAG + CALENDAR.id).performTouchInput {
            down(center)
            val end = to - start.topLeft
            repeat(STEPS) { step -> moveTo(center + (end - center) * ((step + 1f) / STEPS)) }
        }
        rule.waitForIdle()

        assertEquals(0, indicatorPixels(BAR_TAG + CALENDAR.id))
        rule.onNodeWithTag(TILE_TAG + CALENDAR.id).performTouchInput { up() }
        rule.waitForIdle()
    }

    private companion object {
        const val STEPS = 8
        val INDICATOR = Color(0xFF00FF00)
    }
}
