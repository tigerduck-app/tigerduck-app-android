package org.ntust.app.tigerduck.ui.screen.classtable

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture.row
import org.ntust.app.tigerduck.ui.theme.LocalVisualStylePolicy
import org.ntust.app.tigerduck.ui.theme.VisualPreset
import org.ntust.app.tigerduck.ui.theme.VisualStylePolicy
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * A school holiday this week fades its day whole on the class table, grey, with no cancelled mark,
 * as iOS `TimetableGridView` (tigerduck-app#1231). The fade is read back from pixels.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h800dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ClassTableHolidayGridTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun text(id: Int) = composeRule.activity.getString(id)

    private val density get() = composeRule.activity.resources.displayMetrics.density

    private var colors: ColorScheme = lightColorScheme()

    /**
     * The theme's colors on a white page, with a clearly blue surface variant: an empty slot, drawn
     * in it at 0.3, then reads blue, so its grey fade cannot pass for the slot as it was.
     */
    private val scheme = lightColorScheme(background = Color.White, surface = Color.White, surfaceVariant = Color(0xFF2E7DFF))

    /** CC900 on Thursday: its morning meeting moved and noted, its afternoon one cancelled. */
    private val changed = CourseChangeFixture.changes(
        row(1, "cancelled", periods = listOf("7", "8")),
        row(2, "room", periods = listOf("2", "3", "4"), values = mapOf("room" to "TR-214")),
        row(4, "note", periods = listOf("3"), values = mapOf("note_zh" to "期中考", "note_en" to "Midterm")),
    )

    private fun week(holidays: Set<Int>) = ClassTableWeek(CourseChangeFixture.thursday, changed, holidays = holidays)

    private fun show(thisWeek: ClassTableWeek?, courses: List<Course> = listOf(CourseChangeFixture.course())) {
        composeRule.setContent {
            MaterialTheme(colorScheme = scheme) {
                colors = MaterialTheme.colorScheme
                CompositionLocalProvider(LocalVisualStylePolicy provides VisualStylePolicy(VisualPreset.TigerDuck)) {
                    Box(Modifier.background(Color.White)) {
                        TimetableGrid(
                            courses = courses,
                            showRoomHints = true,
                            weekdays = listOf(1, 2, 3, 4, 5),
                            periods = ClassTableCellLayout.activePeriods(courses),
                            courseNosWithAssignments = emptySet(),
                            thisWeek = thisWeek,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun labels(): List<String> =
        composeRule.onAllNodes(hasContentDescription("Compilers", substring = true)).fetchSemanticsNodes()
            .mapNotNull { node -> node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString() }

    @Test
    fun `a holiday's class shows no cancelled mark and keeps its other changes`() {
        show(week(holidays = setOf(4)))
        val labels = labels()
        assertEquals(2, labels.size)
        assertTrue(labels.toString(), labels.none { text(R.string.course_card_cancelled) in it })
        assertTrue(labels.toString(), labels.any { "TR-214" in it && "Midterm" in it })
    }

    @Test
    fun `a cancelled class on another day still says so`() {
        show(week(holidays = setOf(5)))
        assertEquals(1, labels().count { text(R.string.course_card_cancelled) in it })
    }

    private fun colorOf(label: String): Color {
        val layouts = mutableListOf<TextLayoutResult>()
        val _ = composeRule.onNodeWithText(label).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
        return layouts.single().layoutInput.style.color
    }

    @Test
    fun `a holiday's weekday reads faded grey, today's too`() {
        show(week(holidays = setOf(4, 5)))
        val faded = colors.onSurfaceVariant.copy(alpha = 0.45f)
        assertEquals("today", faded, colorOf(text(R.string.weekday_thu_short)))
        assertEquals(faded, colorOf(text(R.string.weekday_fri_short)))
        assertEquals(colors.onSurfaceVariant, colorOf(text(R.string.weekday_mon_short)))
    }

    @Test
    fun `today keeps the accent on a week whose holiday falls on another day`() {
        show(week(holidays = setOf(5)))
        assertEquals(colors.primary, colorOf(text(R.string.weekday_thu_short)))
        assertEquals(colors.onSurfaceVariant.copy(alpha = 0.45f), colorOf(text(R.string.weekday_fri_short)))
    }

    @Test
    fun `a holiday fades its courses as iOS does, its empty slots less`() {
        assertEquals(0.45f, TimetableFade.HOLIDAY)
        assertEquals(0.75f, TimetableFade.HOLIDAY_EMPTY_CELL)
        assertEquals(0.75f, CellRole.Empty.holidayAlpha)
        assertEquals(0.45f, CellRole.SoloStart(CourseChangeFixture.course(), spanCount = 3).holidayAlpha)
        assertEquals(0.45f, CellRole.Skip.holidayAlpha)
    }

    /** Compilers on Wednesday and Thursday, periods 2 to 4. */
    private val twice = Course.fromSchedule(
        courseNo = "CC900",
        courseName = "Compilers",
        classroom = "T4-501",
        schedule = mapOf(3 to listOf("2", "3", "4"), 4 to listOf("2", "3", "4")),
    )

    @Test
    fun `a holiday's courses and empty slots fade grey, the empty slots less`() {
        show(ClassTableWeek(CourseChangeFixture.thursday, CourseChangeFixture.changes(), holidays = setOf(4)), courses = listOf(twice))
        val (wednesday, thursday) = composeRule.onAllNodes(hasContentDescription("Compilers", substring = true))
            .fetchSemanticsNodes().map { it.boundsInRoot }.sortedBy { it.left }
        val pixels = composeRule.onRoot().captureToImage().toPixelMap()

        val held = dominant(pixels, wednesday)
        assertTrue("the class held keeps its color: $held", spread(held) > 0.1f)
        assertClose(faded(held, TimetableFade.HOLIDAY), dominant(pixels, thursday))

        // The row under the classes, empty on every day: Monday's as it is, the holiday's faded less.
        val column = thursday.left - wednesday.left
        val pitch = (wednesday.height + 2 * density) / 3
        val y = (wednesday.bottom + density + pitch / 2).toInt()
        val empty = pixels[(wednesday.center.x - 2 * column).toInt(), y]
        assertTrue("an empty slot is drawn there, in the theme's blue: $empty", spread(empty) > 0.1f)
        assertClose(faded(empty, TimetableFade.HOLIDAY_EMPTY_CELL), pixels[thursday.center.x.toInt(), y])
    }

    @Test
    fun `a plain timetable fades no day`() {
        show(null, courses = listOf(twice))
        val (wednesday, thursday) = composeRule.onAllNodes(hasContentDescription("Compilers", substring = true))
            .fetchSemanticsNodes().map { it.boundsInRoot }.sortedBy { it.left }
        val pixels = composeRule.onRoot().captureToImage().toPixelMap()
        assertClose(dominant(pixels, wednesday), dominant(pixels, thursday))
    }

    private fun thursdayOnly(courseNo: String, name: String) =
        Course.fromSchedule(courseNo = courseNo, courseName = name, classroom = "T4-501", schedule = mapOf(4 to listOf("2", "3", "4")))

    /**
     * A switch from the user's own table, where they keep Thursday's classes, to someone else's,
     * where the holiday fades Thursday, with another course in the slot: the leaving tile fades out
     * as its own table drew it, and the arriving one is grey.
     */
    @Test
    fun `a tile leaving in a switch keeps its own table's look`() {
        val own = listOf(thursdayOnly("CC900", "Compilers")) to ClassTableWeek(CourseChangeFixture.thursday, CourseChangeFixture.changes())
        val theirs = listOf(thursdayOnly("CC901", "Databases")) to
            ClassTableWeek(CourseChangeFixture.thursday, CourseChangeFixture.changes(), holidays = setOf(4))
        var table by mutableStateOf(own)
        composeRule.setContent {
            MaterialTheme(colorScheme = scheme) {
                CompositionLocalProvider(LocalVisualStylePolicy provides VisualStylePolicy(VisualPreset.TigerDuck)) {
                    Box(Modifier.background(Color.White)) {
                        TimetableGrid(
                            courses = table.first,
                            showRoomHints = false,
                            weekdays = listOf(1, 2, 3, 4, 5),
                            periods = ClassTableCellLayout.activePeriods(table.first),
                            courseNosWithAssignments = emptySet(),
                            thisWeek = table.second,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val slot = composeRule.onAllNodes(hasContentDescription("Compilers", substring = true)).fetchSemanticsNodes().single().boundsInRoot

        composeRule.mainClock.autoAdvance = false
        table = theirs
        // Frame by frame until the switch has put the arriving tile in the slot; the leaving one is
        // still there then, at the start of its 100 ms fade out.
        fun tiles(name: String) = composeRule.onAllNodes(hasContentDescription(name, substring = true)).fetchSemanticsNodes()
        var frames = 0
        while (tiles("Databases").isEmpty() && frames++ < 10) composeRule.mainClock.advanceTimeByFrame()
        assertEquals("the leaving tile is still in the slot", 1, tiles("Compilers").size)
        val leaving = dominant(composeRule.onRoot().captureToImage().toPixelMap(), slot)
        assertTrue("the leaving tile keeps its color: $leaving", spread(leaving) > 0.15f)

        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        val arrived = dominant(composeRule.onRoot().captureToImage().toPixelMap(), slot)
        assertTrue("the arriving tile is grey: $arrived", spread(arrived) < 0.02f)
    }

    /** The color most of [bounds] shows, its rounded corners left out: a block's fill, not its text. */
    private fun dominant(pixels: PixelMap, bounds: Rect): Color {
        val inset = (4 * density).toInt()
        val counts = HashMap<Color, Int>()
        for (x in bounds.left.toInt() + inset until bounds.right.toInt() - inset) {
            for (y in bounds.top.toInt() + inset until bounds.bottom.toInt() - inset) {
                counts.merge(pixels[x, y], 1, Int::plus)
            }
        }
        return counts.maxBy { it.value }.key
    }

    private fun spread(color: Color): Float =
        maxOf(color.red, color.green, color.blue) - minOf(color.red, color.green, color.blue)

    /**
     * [color], drawn over white, as a holiday draws it: without its color, as SwiftUI's
     * `grayscale(1)` and Android's saturation matrix weigh the channels, at [alpha] over the white.
     */
    private fun faded(color: Color, alpha: Float): Color {
        val grey = 0.213f * color.red + 0.715f * color.green + 0.072f * color.blue
        val channel = alpha * grey + (1 - alpha)
        return Color(channel, channel, channel)
    }

    private fun assertClose(expected: Color, actual: Color) {
        val close = abs(expected.red - actual.red) <= TOLERANCE &&
            abs(expected.green - actual.green) <= TOLERANCE &&
            abs(expected.blue - actual.blue) <= TOLERANCE
        assertTrue("expected $expected, was $actual", close)
    }

    private companion object {
        /** Five steps of 255 per channel, for the rounding of two blends. */
        const val TOLERANCE = 5f / 255
    }
}
