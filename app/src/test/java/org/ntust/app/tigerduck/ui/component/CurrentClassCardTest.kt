package org.ntust.app.tigerduck.ui.component

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertRangeInfoEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.preferences.CourseNameScale
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture.course
import org.ntust.app.tigerduck.ui.theme.TigerDuckTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The today strip's card of the class going on: its progress bar alone says so, and it lines up with the cards beside it. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en-rUS")
class CurrentClassCardTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    /** The text's own bounds: a card's whole content is one node in the merged tree. */
    private fun bounds(text: String) = composeRule.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun top(text: String) = bounds(text).top
    private fun bottom(text: String) = bounds(text).bottom

    private fun show(rowHeight: Modifier = Modifier.height(IntrinsicSize.Max)) = composeRule.setContent {
        Row(rowHeight) {
            CurrentClassCard(
                course = course().copy(courseName = "Going on"), blockStartMinute = 550, blockEndMinute = 730, currentMinute = 640,
                weekday = 4, periods = listOf("2", "3", "4"), onClick = {}, modifier = Modifier.fillMaxHeight(),
            )
            CourseCard(course = course().copy(courseName = "Later"), timeRange = "13:20-15:10", weekday = 4, onClick = {}, modifier = Modifier.fillMaxHeight())
        }
    }

    @Test
    fun `no label says it is the current class, and the progress bar tells a screen reader`() {
        show()
        val label = composeRule.activity.getString(R.string.course_card_current_class)
        assertTrue(composeRule.onAllNodesWithText(label).fetchSemanticsNodes().isEmpty())
        composeRule.onNodeWithContentDescription(label).assertRangeInfoEquals(ProgressBarRangeInfo(0.5f, 0f..1f))
    }

    @Test
    fun `its name and its time stand level with the other cards'`() {
        show()
        assertEquals(top("Later"), top("Going on"), 1f)
        assertEquals(bottom("13:20-15:10"), bottom("09:10\u202F–\u200912:10"), 1f)
    }

    @Test
    fun `beside a taller card its time stays at the bottom`() {
        show(Modifier.height(200.dp))
        assertEquals(top("Later"), top("Going on"), 1f)
        assertEquals(bottom("13:20-15:10"), bottom("09:10\u202F–\u200912:10"), 1f)
    }

    @Test
    fun `its name takes the size set for course names, as the other cards' does`() {
        val before = TigerDuckTheme.courseNameScale
        try {
            TigerDuckTheme.setCourseNameScale(1.35f)
            show()
            assertEquals(fontSize("Later"), fontSize("Going on"), 0f)
            assertEquals(14f * 1.35f, fontSize("Going on"), 0.01f)
        } finally {
            TigerDuckTheme.setCourseNameScale(before)
        }
    }

    @Test
    fun `a name of two lines at the largest size keeps them apart, and at 100 percent is spaced as ever`() {
        val before = TigerDuckTheme.courseNameScale
        try {
            TigerDuckTheme.setCourseNameScale(CourseNameScale.MAX)
            // Broken by hand: Robolectric measures glyphs nearly zero wide.
            val name = "Computer\nOrganization"
            composeRule.setContent { CourseCard(course = course().copy(courseName = name), timeRange = "13:20-15:10", weekday = 4, onClick = {}) }
            val large = layout(name).layoutInput.style
            assertEquals(2, layout(name).lineCount)
            assertTrue("${large.lineHeight} for ${large.fontSize}", large.lineHeight.value >= large.fontSize.value)
            composeRule.runOnIdle { TigerDuckTheme.setCourseNameScale(1f) }
            composeRule.waitForIdle()
            assertEquals(20f, layout(name).layoutInput.style.lineHeight.value, 0f)
        } finally {
            TigerDuckTheme.setCourseNameScale(before)
        }
    }

    private fun fontSize(text: String): Float = layout(text).layoutInput.style.fontSize.value

    private fun layout(text: String): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        val _ = composeRule.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        return layouts.single()
    }
}
