// The parts of the course detail above its Moodle section, top to bottom; see CourseDetailContent.

package org.ntust.app.tigerduck.ui.screen.classtable

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.shared.timeline.ClassSlot
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.ui.component.pageChangeInk
import org.ntust.app.tigerduck.ui.screen.coursemoodle.cardDividerColor
import org.ntust.app.tigerduck.ui.theme.LocalVisualStylePolicy
import org.ntust.app.tigerduck.util.formatCredits

@Composable
internal fun CourseDetailTitle(
    course: Course,
    title: String,
    isWithdrawn: Boolean,
    onRename: (() -> Unit)?,
    onOpenSyllabus: (() -> Unit)?,
    onOpenInMoodle: (() -> Unit)?,
) {
    val courseColor = LocalVisualStylePolicy.current.courseAccentColor(
        courseColor = courseColorVibrant(course.courseNo, ownerCourseColor(course.courseNo)),
        tint = courseColorThemed(course.courseNo, ownerCourseColor(course.courseNo)),
    )

    // Title with a course-coloured accent bar under it, so the cards below
    // read as belonging to *this* course at a glance.
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .weight(1f)
                    .semantics { heading() },
            )
            if (onRename != null) {
                IconButton(onClick = onRename) {
                    Icon(
                        imageVector = Icons.Filled.Edit,
                        contentDescription = stringResource(R.string.class_table_rename_title),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            // Left of "Open in Moodle", as on the iPhone.
            if (onOpenSyllabus != null) {
                IconButton(onClick = onOpenSyllabus) {
                    Icon(
                        imageVector = Icons.Filled.Description,
                        contentDescription = stringResource(R.string.course_detail_syllabus),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (onOpenInMoodle != null) {
                IconButton(onClick = onOpenInMoodle) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = stringResource(R.string.a11y_course_detail_open_moodle),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        CourseTitleBar(courseColor, isWithdrawn)
    }
}

/** The classroom and time cards; [meeting] is the shown day's as the school changed it, null for the timetable's. */
@Composable
internal fun CourseDetailPlaceAndTime(classroom: String, timeRange: String?, meeting: ClassSlot?) {
    val dash = "—"
    val ink = pageChangeInk()
    val cancelledLabel = stringResource(R.string.course_card_cancelled)
    // The shown day's change takes the card's value, in the change ink, as on iOS.
    val movedRoom = meeting?.takeIf { it.hasChangedRoom }?.room(stringResource(R.string.course_change_online))
    val changedTime = when {
        meeting == null -> null
        meeting.isCancelled -> meeting.cancelledText(cancelledLabel, LocalConfiguration.current.locales[0])
        meeting.hasChangedTime -> "${hourMinute(meeting.start)} - ${hourMinute(meeting.end)}"
        else -> null
    }
    val timeValue = changedTime ?: timeRange?.takeIf { it.isNotBlank() } ?: dash

    SideBySideOrStacked(gap = 12.dp) {
        LocationCard(
            label = stringResource(R.string.course_detail_classroom_label),
            location = movedRoom ?: classroom,
            valueColor = if (movedRoom != null) ink else null,
        )
        EmphasisCard(
            label = stringResource(R.string.course_detail_time_label),
            value = timeValue,
            valueColor = if (changedTime != null) ink else null,
        )
    }
}

private fun hourMinute(time: java.time.LocalTime): String = "%02d:%02d".format(time.hour, time.minute)

@Composable
internal fun CourseDetailInfoRows(course: Course, finalGrade: String?) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        CopyInfoRow(
            label = stringResource(R.string.course_detail_instructor_label),
            value = course.instructor,
            clipLabel = "instructor",
            copyLabel = stringResource(R.string.course_detail_copy_instructor),
            copiedMessage = stringResource(R.string.course_detail_instructor_copied),
        )
        // The course code is what students paste into 加退選, the portal search
        // and group chats, so the row that shows it also hands it over.
        CopyInfoRow(
            label = stringResource(R.string.course_detail_code_label),
            value = course.courseNo,
            clipLabel = "course_no",
            copyLabel = stringResource(R.string.course_detail_copy_code),
            copiedMessage = stringResource(R.string.course_detail_code_copied),
        )
        CourseDetailMetadata.dimension(course.dimension)?.let {
            InfoRow(
                label = stringResource(R.string.course_detail_dimension_label),
                value = it,
            )
        }
        CourseDetailMetadata.durationLabel(course.allYear)?.let {
            InfoRow(
                label = stringResource(R.string.course_detail_duration_label),
                value = stringResource(it),
            )
        }
        // Required or elective, between the duration and the credits as on the iPhone.
        CourseDetailMetadata.requireOptionLabel(course.requireOption)?.let {
            InfoRow(
                label = stringResource(R.string.course_detail_require_option_label),
                value = stringResource(it),
            )
        }
        InfoRow(
            label = stringResource(R.string.course_detail_credits_label),
            value = course.credits.formatCredits(),
        )
        InfoRow(
            label = stringResource(R.string.course_detail_enrollment_label),
            value = "${course.enrolledCount} / ${course.maxCount}",
        )
        if (finalGrade != null) {
            InfoRow(label = stringResource(R.string.course_detail_grade_label), value = finalGrade)
        }
    }
}

@Composable
internal fun CourseDetailAssignments(assignments: List<Assignment>, onOpenAssignment: (Assignment) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Text(
            text = stringResource(R.string.course_detail_incomplete_assignments),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.semantics { heading() },
        )
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
            Column {
                assignments.forEachIndexed { index, assignment ->
                    if (index > 0) {
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 56.dp),
                            color = cardDividerColor(),
                        )
                    }
                    CourseDetailAssignmentRow(assignment) { onOpenAssignment(assignment) }
                }
            }
        }
    }
}
