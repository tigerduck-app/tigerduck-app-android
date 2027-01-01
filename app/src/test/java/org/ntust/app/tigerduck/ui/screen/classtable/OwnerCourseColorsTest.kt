package org.ntust.app.tigerduck.ui.screen.classtable

import android.app.Application
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.penpal.PenPalAllows
import org.ntust.app.tigerduck.penpal.PenPalRecord
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.ui.theme.TigerDuckTheme
import org.ntust.app.tigerduck.ui.theme.VisualPreset
import org.ntust.app.tigerduck.ui.theme.VisualStylePolicy
import org.ntust.app.tigerduck.ui.theme.courseColorPalette
import org.ntust.app.tigerduck.ui.theme.courseColorPaletteDark
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

/**
 * A pen pal's class table in the colors they gave their courses (iOS ImportedPerson.courses(in:),
 * ColorState.hex(of:in:)): theirs over the user's, and for a course they gave none, the palette's
 * for its number, never the user's own pick. Robolectric, for the user's own hex picks.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class OwnerCourseColorsTest {

    private val style = VisualStylePolicy(VisualPreset.TigerDuck)

    @After
    fun tearDown() {
        TigerDuckTheme.clearCourseColorMap()
        TigerDuckTheme.setDarkMode(false)
    }

    /** The user picked a color of their own for calculus. */
    private fun userPicked() = TigerDuckTheme.buildCourseColorMap(
        listOf(Course(courseNo = CALCULUS, courseName = "Calculus", customColorHex = "#123456")),
    )

    private fun penPal(colors: Map<String, String>): ImportedPerson {
        val switches = PenPalAllows(latestClassTable = true, pastClassTables = true, clubs = false, assignments = false)
        return ImportedPerson(
            id = "6f1c2d1e-0b8a-4a57-9a8e-3c1f0e2d4b51", studentId = "B11300003", nickname = "Lin",
            importedAt = Instant.EPOCH, sharedAt = null, terms = emptyList(),
            penPal = PenPalRecord("林", Instant.EPOCH, switches, switches, colors = mapOf("1151" to colors)),
        )
    }

    /** The palette's color for [courseNo] by its number's hash, as a course with no pick of anyone's starts. */
    private fun paletteOf(courseNo: String): Color =
        courseColorPalette[courseNo.fold(0) { acc, c -> (acc * 31 + c.code) and 0x7FFFFFFF } % courseColorPalette.size]

    private fun rgb(color: Color): Int = color.toArgb() and 0xFFFFFF

    @Test
    fun `the owner's color beats the user's own pick, and the user's own class table keeps the pick`() {
        userPicked()
        val owner = penPal(mapOf(CALCULUS to "#D35400")).ownerColors("1151")

        assertEquals(0xD35400, ownerCourseColor(owner, CALCULUS))
        assertEquals(Color(0xFFD35400), courseColorVibrant(CALCULUS, ownerCourseColor(owner, CALCULUS)))
        assertEquals(
            style.classTableCourseFill(Color(0xFFD35400), Color(0xFFD35400), isDark = false),
            style.courseFill(CALCULUS, ownerCourseColor(owner, CALCULUS)),
        )
        assertEquals(style.classTableCourseOutline(Color(0xFFD35400)), style.courseOutline(CALCULUS, 0xD35400))

        assertNull("the user's own class table is drawn in the user's colors", ownerCourseColor(null, CALCULUS))
        assertEquals(Color(0xFF123456), courseColorVibrant(CALCULUS, null))
        assertEquals(style.classTableCourseFill(Color(0xFF123456), Color(0xFF123456), isDark = false), style.courseFill(CALCULUS, null))
    }

    @Test
    fun `a color that is no hex, or none at all, falls back to the palette's for the course number`() {
        userPicked()
        val owner = penPal(mapOf(CALCULUS to "orange")).ownerColors("1151")

        assertEquals(rgb(paletteOf(CALCULUS)), ownerCourseColor(owner, CALCULUS))
        assertEquals(rgb(paletteOf(CIRCUITS)), ownerCourseColor(owner, CIRCUITS))
        assertEquals(paletteOf(CALCULUS), courseColorVibrant(CALCULUS, ownerCourseColor(owner, CALCULUS)))
    }

    @Test
    fun `in dark mode an owner's palette color takes its dark variant, as the user's own does`() {
        TigerDuckTheme.setDarkMode(true)
        val light = courseColorPalette[3]

        assertEquals(courseColorPaletteDark[3], courseColorThemed(CALCULUS, rgb(light)))
        assertEquals("a color of the owner's own stays as it is", Color(0xFFD35401), courseColorThemed(CALCULUS, 0xD35401))
        assertEquals(courseColorPaletteDark[3], style.courseFill(CALCULUS, rgb(light)))
    }

    @Test
    fun `a course's row in a list is marked in the owner's color, as the conflict picker lists a pen pal's courses`() {
        userPicked()
        val owner = ownerCourseColor(penPal(mapOf(CALCULUS to "#D35400")).ownerColors("1151"), CALCULUS)

        assertEquals(style.courseAccentColor(Color(0xFFD35400), Color(0xFFD35400)), style.courseSwatch(CALCULUS, owner))
        assertEquals(style.courseAccentColor(Color(0xFF123456), Color(0xFF123456)), style.courseSwatch(CALCULUS, null))
    }

    private companion object {
        const val CALCULUS = "MA1010001"
        const val CIRCUITS = "EE1010002"
    }
}
