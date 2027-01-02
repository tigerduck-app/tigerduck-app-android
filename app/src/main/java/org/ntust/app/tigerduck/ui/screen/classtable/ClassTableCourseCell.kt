// The ordinary single-course cell, and the course-name text that has to
// fit inside it. 衝堂 (two or more courses in one slot) is a different
// enough layout problem to live in ClassTableConflictCells.kt.

package org.ntust.app.tigerduck.ui.screen.classtable

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.shared.time.TimeRange
import org.ntust.app.tigerduck.shared.timeline.ClassSlot
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.ui.component.CourseName
import org.ntust.app.tigerduck.ui.component.courseChangeInk
import org.ntust.app.tigerduck.ui.component.isEnglishUiLanguage
import org.ntust.app.tigerduck.ui.component.middleEllipsize
import org.ntust.app.tigerduck.ui.theme.LocalVisualStylePolicy
import org.ntust.app.tigerduck.ui.theme.TigerDuckTheme

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SoloCourseCell(
    course: Course,
    /** The room to print in the bottom-left corner, or null for none. */
    roomHint: String?,
    spanCount: Int,
    dayColWidth: androidx.compose.ui.unit.Dp,
    cellHeight: androidx.compose.ui.unit.Dp,
    x: androidx.compose.ui.unit.Dp,
    y: androidx.compose.ui.unit.Dp,
    weekday: Int,
    /**
     * The period the tile starts at, which its TalkBack label names. Null reads the label
     * without it, as before tiles named their period.
     */
    periodId: String? = null,
    hasAssignment: Boolean,
    assignmentsIgnored: Boolean,
    /** Whether a required course's cell is outlined; see [AppPreferences.outlineRequiredCourses]. */
    outlineRequired: Boolean = false,
    onTap: () -> Unit,
    /** Null on someone else's class table, which is read-only and has no menu. */
    onLongPress: (() -> Unit)?,
    onRename: (Course) -> Unit,
    onPickColor: (Course) -> Unit,
    /** Null where the menu does not offer it; see [ClassTableViewModel.canIgnoreAssignments]. */
    onToggleIgnoreAssignments: ((Course) -> Unit)?,
    onDelete: (Course) -> Unit,
    /** The block as the school changed it on its column's date; null for the timetable's. */
    change: ClassSlot? = null,
    /** Whether the table shows rooms, for a moved room to show though [roomHint] is null. */
    showsRooms: Boolean = roomHint != null,
) {
    val style = LocalVisualStylePolicy.current
    val tiles = style.drawsPeriodTiles
    val cancelled = change?.isCancelled == true
    // A cancelled class stays in place, faded and struck through, as on iOS.
    val cellBg = style.courseFill(course.courseNo, ownerCourseColor(course.courseNo)).let { if (cancelled) it.copy(alpha = it.alpha * TimetableFade.FILL) else it }
    val cellTextColor = style.classTableCourseTextColor(TigerDuckTheme.isDarkMode, faded = cancelled).let { if (cancelled) it.copy(alpha = TimetableFade.TEXT) else it }
    val nameDecoration = if (cancelled) TextDecoration.LineThrough else null
    val cellSecondaryColor = style.classTableCourseSecondaryTextColor(TigerDuckTheme.isDarkMode, faded = cancelled)
    val ink = courseChangeInk(style.classTableCourseFillIsDark(TigerDuckTheme.isDarkMode, faded = cancelled))
    val outline = if (outlineRequired && course.isRequired) style.courseOutline(course.courseNo, ownerCourseColor(course.courseNo)) else null
    val blockShape = RoundedCornerShape(if (tiles) PERIOD_TILE_CORNER else 6.dp)
    var showMenu by remember { mutableStateOf(false) }
    val cancelledLabel = stringResource(R.string.course_card_cancelled)
    val online = stringResource(R.string.course_change_online)
    val locale = LocalConfiguration.current.locales[0]
    val isAssessment = change?.assessment != null
    val cellLabel = classTableCellLabels().label(
        course, weekday, periodId, hasAssignment, assignmentsIgnored,
        room = change?.takeIf { it.hasChangedRoom }?.room(online), isAssessment = isAssessment,
    ).let { label -> change?.let { label + spokenChanges(it, cancelledLabel, locale) } ?: label }
    val bottomLine = blockBottomLine(change, roomHint, showsRooms, cancelledLabel, online, locale)
    val timeLine = change?.takeIf { !cancelled }?.let(::changedTimeText)
    // A notch under the course name, so the name keeps the visual weight:
    // the room is a reminder, not a second title.
    val hintFontSize = classTableHintFontSize(TigerDuckTheme.courseNameScale)
    val hintLineHeight = classTableHintLineHeight(TigerDuckTheme.courseNameScale)
    val lineSpace = with(LocalDensity.current) { classTableHintLine(TigerDuckTheme.courseNameScale) } + 2.dp
    val hintSpace = if (bottomLine == null) 0.dp else lineSpace
    val topSpace = if (timeLine == null) 0.dp else lineSpace
    Box(
        modifier = Modifier
            .width(dayColWidth)
            .height(cellHeight * spanCount)
            .absoluteOffset(x = x, y = y)
            .padding(1.dp)
            .clip(blockShape)
            // Period tiles fill themselves, leaving the gaps between them bare,
            // and each draws its own outline.
            .then(if (tiles) Modifier else Modifier.background(cellBg).requiredCourseOutline(outline, blockShape))
            .combinedClickable(
                onClick = onTap,
                // The app vibrates for this long press itself, through the Vibration setting;
                // Compose's own buzz would land on top of it and ignore that setting.
                hapticFeedbackEnabled = false,
                onLongClick = onLongPress?.let { press ->
                    {
                        press()
                        showMenu = true
                    }
                },
            )
            // The label stands for the name, room hint and badge drawn inside.
            // Cleared here, after the clickable, rather than on a child: a child
            // that clears its own semantics leaves this node unclickable to
            // TalkBack, and a clear before the clickable would drop its actions.
            .clearAndSetSemantics {
                contentDescription = cellLabel
                role = Role.Button
            },
    ) {
        if (tiles) {
            ClassTablePeriodTiles(
                name = course.displayName, isAssessment = isAssessment,
                spanCount = spanCount,
                cellHeight = cellHeight,
                fill = cellBg,
                textColor = cellTextColor,
                nameDecoration = nameDecoration,
                firstTileTopSpace = topSpace,
                // A tile's third line reaches the bottom corners, so the last
                // tile also leaves its line to the mark, not only to the hint.
                lastTileBottomSpace = if (hasAssignment || assignmentsIgnored) {
                    maxOf(hintSpace, CORNER_MARK_SPACE)
                } else {
                    hintSpace
                },
                outline = outline,
            )
        } else {
            ClassTableCourseNameText(
                text = course.displayName, isAssessment = isAssessment,
                color = cellTextColor,
                textDecoration = nameDecoration,
                maxLines = if (spanCount >= 2) 3 else 2,
                modifier = Modifier
                    .padding(2.dp)
                    // Hand the hint's line back to it. Without this the centred
                    // name keeps the whole cell, and a two-line name in a
                    // one-period cell prints straight through the room.
                    .padding(bottom = hintSpace, top = topSpace)
                    .align(Alignment.Center),
            )
        }
        if (bottomLine != null) {
            val moved = bottomLine.moved
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    // Clear of the assignment badge in the opposite corner.
                    .padding(
                        start = 3.dp,
                        bottom = 2.dp,
                        end = if (hasAssignment || assignmentsIgnored) 18.dp else 3.dp,
                    ),
            ) {
                if (moved) {
                    Icon(
                        Icons.Filled.SwapHoriz,
                        contentDescription = null,
                        tint = ink,
                        modifier = Modifier.size(with(LocalDensity.current) { hintLineHeight.toDp() }),
                    )
                }
                Text(
                    text = bottomLine.text,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (moved) ink else cellSecondaryColor,
                    fontWeight = if (bottomLine.cancelled || moved) FontWeight.SemiBold else null,
                    fontSize = hintFontSize,
                    lineHeight = hintLineHeight,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (timeLine != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    // Clear of the note mark in the opposite corner.
                    .padding(start = 3.dp, top = 2.dp, end = if (change.notes.isNotEmpty()) 14.dp else 3.dp),
            ) {
                Icon(
                    Icons.Filled.Schedule,
                    contentDescription = null,
                    tint = ink,
                    modifier = Modifier.size(with(LocalDensity.current) { hintLineHeight.toDp() }),
                )
                Text(
                    text = timeLine,
                    style = MaterialTheme.typography.labelSmall,
                    color = ink,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = hintFontSize,
                    lineHeight = hintLineHeight,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (change?.notes?.isNotEmpty() == true) {
            Icon(
                Icons.AutoMirrored.Filled.Chat,
                contentDescription = null,
                tint = ink,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(3.dp)
                    .size(9.dp),
            )
        }
        CourseCellBadge(
            hasAssignment = hasAssignment,
            assignmentsIgnored = assignmentsIgnored,
            tint = cellSecondaryColor,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(3.dp)
                .size(12.dp),
        )
        DropdownMenu(
            expanded = showMenu,
            onDismissRequest = { showMenu = false },
            shape = RoundedCornerShape(12.dp),
        ) {
            CourseEditMenuItems(
                assignmentsIgnored = assignmentsIgnored,
                onRename = { showMenu = false; onRename(course) },
                onPickColor = { showMenu = false; onPickColor(course) },
                onToggleIgnoreAssignments = onToggleIgnoreAssignments?.let { toggle ->
                    { showMenu = false; toggle(course) }
                },
                onDelete = { showMenu = false; onDelete(course) },
            )
        }
    }
}

/** A block's bottom line: its room, or the school's change to it. */
internal data class BlockLine(val text: String, val moved: Boolean, val cancelled: Boolean)

/**
 * The cancellation and its note in [locale]'s language whether or not rooms show, else a moved room,
 * or [online] for a class held online, where they do, though the timetable named none; else the room hint.
 */
internal fun blockBottomLine(change: ClassSlot?, roomHint: String?, showsRooms: Boolean, cancelled: String, online: String, locale: java.util.Locale): BlockLine? =
    when {
        change?.isCancelled == true -> BlockLine(change.cancelledText(cancelled, locale), moved = false, cancelled = true)
        change?.hasChangedRoom == true && showsRooms -> BlockLine(change.room(online), moved = true, cancelled = false)
        else -> roomHint?.let { BlockLine(it, moved = false, cancelled = false) }
    }

/**
 * A changed block's time as the block shows it: both ends, the start alone, or the end alone. A
 * block whose inner meeting moved while its own ends held shows both ends, as neither end alone moved.
 */
internal fun changedTimeText(meeting: ClassSlot): String? = when {
    meeting.innerTimesChanged && meeting.originalStart == null && meeting.originalEnd == null -> TimeRange.text(hm(meeting.start), hm(meeting.end))
    else -> TimeRange.partial(meeting.originalStart?.let { hm(meeting.start) }, meeting.originalEnd?.let { hm(meeting.end) })
}

/**
 * What TalkBack adds for a changed block, after the label that already names a moved room: the
 * cancellation and its note, or the new time, then the notes.
 */
internal fun spokenChanges(meeting: ClassSlot, cancelled: String, locale: java.util.Locale): String {
    val time = TimeRange.text(hm(meeting.start), hm(meeting.end)).takeIf { meeting.hasChangedTime }
    val parts = if (meeting.isCancelled) listOfNotNull(cancelled, meeting.cancelledNote(locale)) else listOfNotNull(time)
    return (parts + meeting.notes.mapNotNull { it.note(locale) }).joinToString("") { ". $it" }
}

private fun hm(time: java.time.LocalTime): String = "%02d:%02d".format(time.hour, time.minute)

/**
 * What a period tile's name leaves below it for the corner mark: the mark's
 * 12dp and 3dp inset, less the 2dp the name already keeps around itself. Any
 * more and a two-line name no longer fits a one-period tile.
 */
private val CORNER_MARK_SPACE = 13.dp

/**
 * A course's long-press actions, in the order the iPhone's menu has them, each
 * with the glyph that makes the list quicker to scan than its words alone;
 * Delete in the error colour, glyph and all, as the one that cannot be undone.
 * Shared by the single-course cell and the per-course sections of a 衝堂
 * cell's menu, so the two menus cannot drift apart.
 */
@Composable
internal fun CourseEditMenuItems(
    assignmentsIgnored: Boolean,
    onRename: () -> Unit,
    onPickColor: () -> Unit,
    /** Null where the menu does not offer it; see [ClassTableViewModel.canIgnoreAssignments]. */
    onToggleIgnoreAssignments: (() -> Unit)?,
    onDelete: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(stringResource(R.string.class_table_rename_title)) },
        leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
        onClick = onRename,
    )
    DropdownMenuItem(
        text = { Text(stringResource(R.string.class_table_pick_color)) },
        leadingIcon = { Icon(Icons.Filled.Palette, contentDescription = null) },
        onClick = onPickColor,
    )
    if (onToggleIgnoreAssignments != null) {
        IgnoreAssignmentsMenuItem(ignored = assignmentsIgnored, onClick = onToggleIgnoreAssignments)
    }
    DropdownMenuItem(
        text = {
            Text(
                stringResource(R.string.class_table_delete),
                color = MaterialTheme.colorScheme.error,
            )
        },
        leadingIcon = {
            Icon(
                Icons.Outlined.Delete,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        },
        onClick = onDelete,
    )
}

/** The long-press action that ignores a course's assignments, or stops ignoring them. */
@Composable
internal fun IgnoreAssignmentsMenuItem(ignored: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = {
            Text(
                stringResource(
                    if (ignored) {
                        R.string.assignment_ignore_course_undo
                    } else {
                        R.string.assignment_ignore_course
                    }
                )
            )
        },
        // The eye says what the action does to the course's marks: closed to
        // start ignoring them, open to see them again.
        leadingIcon = {
            Icon(
                if (ignored) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
                contentDescription = null,
            )
        },
        onClick = onClick,
    )
}

@Composable
internal fun ClassTableCourseNameText(
    text: String,
    color: Color,
    maxLines: Int,
    modifier: Modifier = Modifier,
    /** A line through the name, as for a cancelled class. */
    textDecoration: TextDecoration? = null,
    /** Whether the class has an assessment that day, which dashes a line under the name; the cell's label reads it. */
    isAssessment: Boolean = false,
) {
    val useMiddle = isEnglishUiLanguage()
    var displayText by remember(text, useMiddle) { mutableStateOf(text) }
    CourseName(
        text = displayText, isAssessment = isAssessment, onDark = LocalVisualStylePolicy.current.courseFillIsDark, readsAssessment = false,
        style = MaterialTheme.typography.labelSmall.copy(lineHeight = classTableNameLineHeight(TigerDuckTheme.courseNameScale)),
        color = color,
        textAlign = TextAlign.Center,
        textDecoration = textDecoration,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
        fontSize = classTableNameFontSize(TigerDuckTheme.courseNameScale),
        onTextLayout = { layout ->
            if (!useMiddle) {
                if (displayText != text) displayText = text
                return@CourseName
            }
            if (!layout.hasVisualOverflow || layout.lineCount == 0) return@CourseName
            val capacity = layout.getLineEnd(layout.lineCount - 1, visibleEnd = true)
            val next = middleEllipsize(text, capacity.coerceAtLeast(5))
            if (next != displayText) displayText = next
        }
    )
}

/**
 * Course-detail popup styled after the iOS app: large title and a slim
 * course-colored bar at the top, then two emphasized cards displaying the
 * fields users glance at most (Classroom and Time), followed by the
 * remaining metadata as label/value rows and the outstanding-assignments
 * list. Rendered as a custom [Dialog] wrapping a Material 3 [Surface] so
 * the layout can flex beyond what [AlertDialog]'s title/text/buttons slots
 * allow, while keeping the same shape, container color, and tonal
 * elevation as other dialogs in the app (see [LoginSheet]).
 */
