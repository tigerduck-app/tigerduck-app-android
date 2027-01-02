// The courses withdrawn from in the second round (二次退選) on the class table: grey blocks marked
// 退選, in what room the term's own courses leave them. Apart from the term's courses, whose cells,
// clusters and marks stay as they are.

package org.ntust.app.tigerduck.ui.screen.classtable

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.clubs.ClubOccurrence
import org.ntust.app.tigerduck.data.model.TimetablePeriod
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.ui.theme.LocalVisualStylePolicy
import org.ntust.app.tigerduck.ui.theme.TigerDuckTheme

/** [span] rows from [firstRow] on [weekday] that show [course], which the student withdrew from. */
internal data class WithdrawnBlock(val course: Course, val weekday: Int, val firstRow: Int, val span: Int) {
    companion object {
        /**
         * The blocks of [withdrawn] on [weekday]. A row one of the term's [courses] takes is that
         * course's, whose class the student goes to, and one the day's [clubs] meet is theirs. One two
         * withdrawn courses share is the first's.
         */
        fun of(
            withdrawn: List<Course>, courses: List<Course>, periods: List<TimetablePeriod>, weekday: Int, clubs: List<ClubOccurrence> = emptyList(),
        ): List<WithdrawnBlock> {
            val blocks = mutableListOf<WithdrawnBlock>()
            periods.forEachIndexed { row, period ->
                if (ClassTableCellLayout.coursesAt(courses, weekday, period.id).isNotEmpty()) return@forEachIndexed
                val time = ClassTableClubLayout.times(period)
                if (clubs.any { it.start < time.end && time.start < it.end }) return@forEachIndexed
                val course = ClassTableCellLayout.coursesAt(withdrawn, weekday, period.id).firstOrNull() ?: return@forEachIndexed
                val above = blocks.lastOrNull()?.takeIf { it.course == course && it.firstRow + it.span == row }
                if (above == null) blocks += WithdrawnBlock(course, weekday, row, 1) else blocks[blocks.lastIndex] = above.copy(span = above.span + 1)
            }
            return blocks
        }
    }
}

/** What a [WithdrawnCourseBlocks] block does: [onTap], and [onDelete] from its long-press menu, which only the user's own has. */
internal class WithdrawnBlockActions(
    val onTap: (course: Course, weekday: Int, periodId: String) -> Unit,
    val onLongPress: (() -> Unit)?,
    val onDelete: (Course) -> Unit,
)

/** [withdrawn]'s blocks on every one of [weekdays], over the grid's rows; none in a class table without any. */
@Composable
internal fun WithdrawnCourseBlocks(
    withdrawn: List<Course>,
    courses: List<Course>,
    weekdays: List<Int>,
    periods: List<TimetablePeriod>,
    /** Where the first weekday's column starts. */
    left: Dp,
    dayColWidth: Dp,
    cellHeight: Dp,
    actions: WithdrawnBlockActions,
    clubs: Map<Int, List<ClubOccurrence>> = emptyMap(),
) {
    if (withdrawn.isEmpty()) return
    weekdays.forEachIndexed { dayIndex, weekday ->
        val day = clubs[weekday].orEmpty()
        val blocks = remember(withdrawn, courses, periods, weekday, day) { WithdrawnBlock.of(withdrawn, courses, periods, weekday, day) }
        for (block in blocks) key(weekday, block.firstRow) {
            WithdrawnCourseCell(
                block, periods[block.firstRow].id, cellHeight, actions,
                Modifier
                    .absoluteOffset(x = left + dayColWidth * dayIndex, y = cellHeight * block.firstRow)
                    .width(dayColWidth),
            )
        }
    }
}

@Composable
private fun WithdrawnCourseCell(block: WithdrawnBlock, periodId: String, cellHeight: Dp, actions: WithdrawnBlockActions, modifier: Modifier) {
    val course = block.course
    val mark = stringResource(R.string.score_grade_withdrew)
    val label = classTableCellLabels().label(course, block.weekday, periodId, hasAssignment = false, assignmentsIgnored = false)
    val corner = if (LocalVisualStylePolicy.current.drawsPeriodTiles) PERIOD_TILE_CORNER else 6.dp
    var showMenu by remember { mutableStateOf(false) }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .height(cellHeight * block.span)
            .padding(1.dp)
            .clip(RoundedCornerShape(corner))
            .background(MaterialTheme.colorScheme.withdrawnFill)
            .combinedClickable(
                onClick = { actions.onTap(course, block.weekday, periodId) },
                // The app vibrates for it itself, through the Vibration setting, as the other cells do.
                hapticFeedbackEnabled = false,
                onLongClick = actions.onLongPress?.let { press -> { press(); showMenu = true } },
            )
            .clearAndSetSemantics {
                contentDescription = "$label. $mark"
                role = Role.Button
            },
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 2.dp)) {
            ClassTableCourseNameText(
                text = course.displayName,
                color = MaterialTheme.colorScheme.withdrawnNameInk,
                // A row short of the other cells', which the mark takes.
                maxLines = if (block.span >= 2) 3 else 1,
            )
            WithdrawnMark(mark)
        }
        DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }, shape = RoundedCornerShape(12.dp)) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.class_table_delete), color = MaterialTheme.colorScheme.error) },
                leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                onClick = { showMenu = false; actions.onDelete(course) },
            )
        }
    }
}

@Composable
private fun WithdrawnMark(mark: String) = Text(
    text = mark,
    style = MaterialTheme.typography.labelSmall,
    color = MaterialTheme.colorScheme.withdrawnMarkInk,
    fontWeight = FontWeight.Bold,
    fontSize = classTableHintFontSize(TigerDuckTheme.courseNameScale),
    lineHeight = classTableHintLineHeight(TigerDuckTheme.courseNameScale),
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
)

/** The grey a withdrawn course is drawn in, whatever its color was: opaque, over the grid's empty tile. */
internal val ColorScheme.withdrawnFill: Color get() = surfaceVariant

/** Its name on [withdrawnFill], quieter than a course's the student takes. */
internal val ColorScheme.withdrawnNameInk: Color get() = onSurfaceVariant

/** The 退選 mark on [withdrawnFill] and on the course detail: the theme's red for text, as [ColorScheme.error] is too close to the greys. */
internal val ColorScheme.withdrawnMarkInk: Color get() = onErrorContainer

/** The bar under a course detail's title in the course's [color]; grey, with 退選 under it, for a course [withdrawn] from. */
@Composable
internal fun CourseTitleBar(color: Color, withdrawn: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(if (withdrawn) MaterialTheme.colorScheme.outline else color),
        )
        if (withdrawn) {
            Text(
                stringResource(R.string.score_grade_withdrew),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.withdrawnMarkInk,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}
