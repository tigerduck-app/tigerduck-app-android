// Draws what the school changed, and an assessment's dashes, on each course surface of the app in
// dark mode and reads the inks back from the pixels: a pastel stays light there, so it takes the
// light theme's inks, and TigerDuck's dark surfaces keep the dark ones.

package org.ntust.app.tigerduck.ui.component

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.shared.timeline.ClassSlot
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture.at
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture.changes
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture.course
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture.row
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture.thursday
import org.ntust.app.tigerduck.shared.timeline.CourseMeetings
import org.ntust.app.tigerduck.ui.screen.classtable.CellRole
import org.ntust.app.tigerduck.ui.screen.classtable.ConflictCourseCell
import org.ntust.app.tigerduck.ui.screen.classtable.SoloCourseCell
import org.ntust.app.tigerduck.ui.screen.home.CourseTimeSlot
import org.ntust.app.tigerduck.ui.screen.home.SlotCard
import org.ntust.app.tigerduck.ui.screen.whatsnew.WhatsNewVisual
import org.ntust.app.tigerduck.ui.screen.whatsnew.courseChangesPage
import org.ntust.app.tigerduck.ui.theme.LocalVisualStylePolicy
import org.ntust.app.tigerduck.ui.theme.TigerDuckTheme
import org.ntust.app.tigerduck.ui.theme.VisualPreset
import org.ntust.app.tigerduck.ui.theme.VisualStylePolicy
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Date
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
// A plain Application: the real one is a Hilt app these tests do not need. A window with room for
// the widest surface at 3 pixels a dp.
@Config(application = Application::class, qualifiers = "w960dp-h1200dp-mdpi")
// Real drawing, so the captured image holds actual pixels.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChangeInkOnPastelTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val morning = listOf("2", "3", "4")

    /** The morning class with an assessment, a new start and a new room. */
    private val changed = CourseMeetings.meeting(
        course(), morning, thursday,
        changes(
            row(1, "assessment", periods = morning, values = mapOf("note_zh" to "期中考", "note_en" to "Midterm exam")),
            row(2, "start", periods = morning, values = mapOf("start" to "09:40")),
            row(3, "room", periods = morning, values = mapOf("room" to "TR-313")),
        ),
    )!!

    @After
    fun resetTheme() {
        TigerDuckTheme.setDarkMode(false)
    }

    private val lightInks = setOf(Color(0xFF7C2D12), Color(0xFFA8473F))
    private val darkInks = setOf(Color(0xFFFDBA74), Color(0xFFEFAAA2))

    /** The inks [content] draws in dark mode under [preset], at 3 pixels a dp for solid strokes. */
    private fun inksInDark(preset: VisualPreset, content: @Composable () -> Unit): Set<Color> {
        TigerDuckTheme.setDarkMode(true)
        composeRule.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                CompositionLocalProvider(
                    LocalVisualStylePolicy provides VisualStylePolicy(preset),
                    LocalDensity provides Density(3f, 1f),
                ) {
                    Box(Modifier.size(312.dp, 400.dp).background(Color.Black)) { content() }
                }
            }
        }
        composeRule.waitForIdle()
        val pixels = composeRule.onRoot().captureToImage().toPixelMap()
        return (lightInks + darkInks).filterTo(mutableSetOf()) { ink ->
            (0 until pixels.height).any { y -> (0 until pixels.width).any { x -> close(pixels[x, y], ink) } }
        }
    }

    private fun close(a: Color, b: Color): Boolean =
        abs(a.red - b.red) < 0.01f && abs(a.green - b.green) < 0.01f && abs(a.blue - b.blue) < 0.01f

    /** The morning class cancelled, with a note of the school's: the note's mark is all that takes a change ink. */
    private val cancelled = CourseMeetings.meeting(
        course(), morning, thursday,
        changes(row(1, "cancelled", periods = morning), row(2, "note", periods = morning, values = mapOf("note_zh" to "補課另行公告", "note_en" to "Make-up to follow"))),
    )!!

    @Composable
    private fun Cell(change: ClassSlot = changed) = SoloCourseCell(
        course = course(), roomHint = "T4-501", spanCount = 3, dayColWidth = 90.dp, cellHeight = 60.dp, x = 0.dp, y = 0.dp,
        weekday = 4, hasAssignment = false, assignmentsIgnored = false, onTap = {}, onLongPress = null, onRename = {},
        onPickColor = {}, onToggleIgnoreAssignments = null, onDelete = {}, change = change,
    )

    @Composable
    private fun Conflict() = ConflictCourseCell(
        cellRole = CellRole.ConflictStart(course(), 2, 0, course().copy(courseNo = "CC901"), 2, 1, 3),
        dayColWidth = 90.dp, cellHeight = 60.dp, x = 0.dp, y = 0.dp, weekday = 4, periodId = "2",
        assessed = setOf("CC900" to 0), hasAssignmentA = false, hasAssignmentB = false, assignmentsIgnoredA = false,
        assignmentsIgnoredB = false, onPickConflict = { _, _, _, _ -> }, onLongPress = null, onRename = {}, onPickColor = {},
        onToggleIgnoreAssignments = null, onDelete = {},
    )

    @Composable
    private fun Card(isFinished: Boolean = false) = CourseCard(
        course = course(), timeRange = "09:40-12:10", isFinished = isFinished, weekday = 4, periods = morning,
        change = changed, onClick = {}, modifier = Modifier.height(120.dp),
    )

    @Composable
    private fun CurrentCard() = CurrentClassCard(
        course = course(), blockStartMinute = 580, blockEndMinute = 730, currentMinute = 600, weekday = 4, periods = morning,
        change = changed, onClick = {}, modifier = Modifier.height(120.dp),
    )

    @Composable
    private fun SliderCard(muted: Boolean) = SlotCard(
        slot = CourseTimeSlot(
            id = "slot", course = course(), periods = morning, start = Date.from(at("09:40")), end = Date.from(at("12:10")),
            date = Date.from(at("00:00")), classSlot = changed, hasChangedTime = true,
        ),
        muted = muted, onClick = {},
    )

    @Composable
    private fun WhatsNewDemo() = (courseChangesPage().visual as WhatsNewVisual.Custom).content(false)

    @Test
    fun `a pastel class table block takes the light inks`() = assertEquals(lightInks, inksInDark(VisualPreset.Tat) { Cell() })

    @Test
    fun `a TigerDuck class table block keeps the dark inks`() = assertEquals(darkInks, inksInDark(VisualPreset.TigerDuck) { Cell() })

    @Test
    fun `a cancelled pastel block, dark as the table shows through, keeps the dark ink on its note's mark`() {
        assertEquals("the school's note", 1, cancelled.notes.size)
        assertEquals(setOf(Color(0xFFFDBA74)), inksInDark(VisualPreset.Tat) { Cell(cancelled) })
    }

    @Test
    fun `a cancelled pastel block writes its name and its cancellation in the dark theme's text`() {
        val _ = inksInDark(VisualPreset.Tat) { Cell(cancelled) }
        assertEquals(Color.White.copy(alpha = 0.45f), colorOf("Compilers"))
        assertEquals(Color.White.copy(alpha = 0.6f), colorOf("Cancelled"))
    }

    /** The one color [text] has on every tile that shows it. */
    private fun colorOf(text: String): Color {
        val layouts = mutableListOf<TextLayoutResult>()
        composeRule.onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes().forEach { node ->
            val _ = node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        }
        return layouts.map { it.layoutInput.style.color }.distinct().single()
    }

    @Test
    fun `a pastel cluster dashes its assessment in the light ink`() =
        assertEquals(setOf(Color(0xFFA8473F)), inksInDark(VisualPreset.Tat) { Conflict() })

    @Test
    fun `a pastel today card takes the light inks`() = assertEquals(lightInks, inksInDark(VisualPreset.Tat) { Card() })

    @Test
    fun `a pastel card of a class over takes the light inks`() =
        assertEquals(lightInks, inksInDark(VisualPreset.Tat) { Card(isFinished = true) })

    @Test
    fun `a TigerDuck today card keeps the dark inks`() = assertEquals(darkInks, inksInDark(VisualPreset.TigerDuck) { Card() })

    @Test
    fun `the pastel current class card takes the light inks`() = assertEquals(lightInks, inksInDark(VisualPreset.Tat) { CurrentCard() })

    @Test
    fun `a pastel time slider card takes the light inks`() =
        assertEquals(lightInks, inksInDark(VisualPreset.Tat) { SliderCard(muted = false) })

    @Test
    fun `a muted pastel time slider card takes the light inks`() =
        assertEquals(lightInks, inksInDark(VisualPreset.Tat) { SliderCard(muted = true) })

    @Test
    fun `a TigerDuck time slider card keeps the dark inks`() =
        assertEquals(darkInks, inksInDark(VisualPreset.TigerDuck) { SliderCard(muted = false) })

    @Test
    fun `What's New draws its pastel class table in the light inks`() =
        assertEquals(lightInks, inksInDark(VisualPreset.Tat) { WhatsNewDemo() })
}
