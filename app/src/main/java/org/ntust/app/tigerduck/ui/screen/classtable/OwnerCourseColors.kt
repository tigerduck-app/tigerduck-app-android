// The colors a class table's courses are drawn in: the user's own, or on a pen pal's class table,
// the colors the pen pal gave their courses (iOS ImportedPerson.courses(in:), SDCourse.color).

package org.ntust.app.tigerduck.ui.screen.classtable

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import org.ntust.app.tigerduck.ui.theme.TigerDuckTheme
import org.ntust.app.tigerduck.ui.theme.VisualStylePolicy
import org.ntust.app.tigerduck.ui.theme.pickFreeCourseColor

/**
 * The course colors of the class table being drawn, `0xRRGGBB` by course number: a pen pal's own
 * ([ShownClassTable.ownerColors]), which win over the user's. Null where the courses are drawn in
 * the user's colors: the user's own class table, and one imported from a share code.
 */
val LocalOwnerCourseColors: ProvidableCompositionLocal<Map<String, Int>?> = staticCompositionLocalOf { null }

/**
 * [courseNo]'s color, `0xRRGGBB`, on a class table drawn in [owner]'s colors: theirs, or for a
 * course they gave none, the palette's for its number, as a course no one picked a color for
 * starts out (iOS ColorState.hex(of:in:)), never the user's own pick. Null for a class table drawn
 * in the user's colors.
 */
internal fun ownerCourseColor(owner: Map<String, Int>?, courseNo: String): Int? =
    owner?.let { it[courseNo] ?: (pickFreeCourseColor(courseNo, emptySet()).toArgb() and 0xFFFFFF) }

/** [ownerCourseColor] on the class table being drawn ([LocalOwnerCourseColors]). */
@Composable
@ReadOnlyComposable
internal fun ownerCourseColor(courseNo: String): Int? = ownerCourseColor(LocalOwnerCourseColors.current, courseNo)

/** [courseNo]'s vivid color: [owner]'s (`0xRRGGBB`, from [ownerCourseColor]) when there is one, else the user's. */
internal fun courseColorVibrant(courseNo: String, owner: Int?): Color =
    owner?.let(::opaque) ?: TigerDuckTheme.courseColorVibrant(courseNo)

/**
 * [courseColorVibrant] for the theme in effect: in dark mode a palette or Moodle color takes its
 * dark variant, the owner's as the user's, and a color of anyone's own choosing stays itself.
 */
internal fun courseColorThemed(courseNo: String, owner: Int?): Color =
    owner?.let { TigerDuckTheme.resolveForMode(opaque(it)) } ?: TigerDuckTheme.courseColor(courseNo)

/**
 * The square a course's row in a list is marked with ([org.ntust.app.tigerduck.ui.component.CourseListRow]):
 * in [owner]'s color when there is one, as the course's block on their class table (iOS SDCourse.color).
 */
internal fun VisualStylePolicy.courseSwatch(courseNo: String, owner: Int?): Color =
    courseAccentColor(courseColor = courseColorVibrant(courseNo, owner), tint = courseColorThemed(courseNo, owner))

private fun opaque(rgb: Int): Color = Color(0xFF000000.toInt() or (rgb and 0xFFFFFF))
