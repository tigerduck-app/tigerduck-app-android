package org.ntust.app.tigerduck.ui.screen.classtable

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.preferences.CourseNameScale
import org.ntust.app.tigerduck.ui.theme.TigerDuckTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Lays a real course name out in the height a one-period row keeps for it ([classTableNameLines])
 * and checks both lines show. The cell itself clears its children's semantics for TalkBack, so the
 * name is measured on its own, at the size and line height the cell draws it.
 */
@RunWith(RobolectricTestRunner::class)
class ClassTableNameFitTest {
    @get:Rule
    val compose = createComposeRule()

    @After
    fun resetScale() = TigerDuckTheme.setCourseNameScale(1f)

    /**
     * A name of two lines, broken where it is: Robolectric measures CJK glyphs nearly zero wide,
     * so the break is made by hand and only the height is under test.
     */
    private fun linesShown(scale: Float): TextLayoutResult {
        TigerDuckTheme.setCourseNameScale(scale)
        compose.setContent {
            with(LocalDensity.current) {
                Box(Modifier.size(width = 64.dp, height = classTableNameLines(scale))) {
                    ClassTableCourseNameText(text = NAME, color = Color.Black, maxLines = 2)
                }
            }
        }
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(NAME).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { val _ = it(layouts) }
        return layouts.single()
    }

    private fun assertBothLinesShow(layout: TextLayoutResult) {
        assertEquals(2, layout.lineCount)
        assertFalse("the second line is cut", layout.didOverflowHeight)
    }

    @Test
    @Config(application = Application::class, qualifiers = "xxhdpi")
    fun `two lines fit at 1x on a 3x screen`() = assertBothLinesShow(linesShown(1f))

    @Test
    @Config(application = Application::class, qualifiers = "420dpi")
    fun `two lines fit at 1x on a fractional density`() = assertBothLinesShow(linesShown(1f))

    @Test
    @Config(application = Application::class, qualifiers = "xxhdpi")
    fun `two lines fit at the largest scale`() = assertBothLinesShow(linesShown(CourseNameScale.MAX))

    @Test
    @Config(application = Application::class, sdk = [36], qualifiers = "420dpi")
    fun `two lines fit under a large system font, which Android scales unevenly`() {
        RuntimeEnvironment.setFontScale(1.5f)
        assertBothLinesShow(linesShown(1.3f))
    }

    private companion object {
        const val NAME = "計算機組織\n與結構"
    }
}
