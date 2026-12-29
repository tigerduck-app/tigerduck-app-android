// The course detail a course cell opens, the page of its sheet (see
// CourseDetailSheet). The Moodle screens it leads to open full screen over the
// sheet's page, and back returns to the sheet. Its row and card primitives, and
// the Moodle hand-off, live here too.

package org.ntust.app.tigerduck.ui.screen.classtable

import android.content.Context
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.shared.timeline.ClassSlot
import org.ntust.app.tigerduck.shared.timeline.CourseChangeRow
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.data.model.sortedByDueDate
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.ui.component.SheetContentScroll
import org.ntust.app.tigerduck.ui.component.courseChangeWords
import org.ntust.app.tigerduck.ui.component.pageChangeInk
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.PenPalAssignmentRoutes
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodleCourseSection
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodleCourseViewModel
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodlePage
import org.ntust.app.tigerduck.ui.screen.coursemoodle.cardDividerColor
import org.ntust.app.tigerduck.ui.screen.coursemoodle.openMoodlePage
import org.ntust.app.tigerduck.ui.theme.LocalVisualStylePolicy
import org.ntust.app.tigerduck.util.formatCredits
import java.time.format.DateTimeFormatter

/**
 * The class table's selected course, in full, as its sheet's page:
 *   1. Title, rename and "Open in Moodle", with the course colour under the title
 *   2. Two emphasis cards side by side: classroom | time
 *   3. The info rows: instructor, code (tap to copy), dimension, duration, credits, enrollment
 *   4. Incomplete assignments, each opening its page full screen, then the course's Moodle
 *      section, whose rows open the Moodle screens full screen
 *
 * A course on someone else's class table shows read-only: no rename, and none of the Moodle
 * course or assignments, which are the signed-in student's; a pen pal's own unfinished
 * assignments instead, while they share them. One opened from Home is the user's own
 * whatever the class table shows. The sheet closes when there is no
 * selected course to show, as after the account signed out or the class table switched.
 */
@Composable
internal fun CourseDetailSheetPage(
    viewModel: ClassTableViewModel,
    browserPreference: String,
    onOpenRoute: (String) -> Unit,
    /** Kept by the sheet's page, so the sheet comes back from a page it opened as far down as it was. */
    scrollState: ScrollState = rememberScrollState(),
    moodleViewModel: MoodleCourseViewModel = hiltViewModel(),
) {
    val selected by viewModel.selectedCourse.collectAsStateWithLifecycle()
    val courses by viewModel.courses.collectAsStateWithLifecycle()
    val liveCourses = viewModel.selectedLiveCopies(viewModel.liveSemesterCourses.collectAsStateWithLifecycle().value)
    val moodleIds by viewModel.moodleCourseIdMap.collectAsStateWithLifecycle()
    val shown by viewModel.shownTable.collectAsStateWithLifecycle()
    val readOnly = viewModel.selectedCourseIsSomeoneElses
    val showsMoodle = !readOnly
    // Every edit of the user's own class table waits while someone else's shows, a rename of a
    // course opened from Home included.
    val isWithdrawn = !viewModel.selectedFromAnotherTerm && selected?.let { shown.isWithdrawn(it.courseNo) } == true
    val canRename = !readOnly && shown.person == null && !isWithdrawn && ClassTableSelection.renames(selected, courses, liveCourses, viewModel.selectedFromAnotherTerm)

    // The course as it is now, so a rename made here shows at once. Someone else's from their
    // class table, not the user's copy of a course both take.
    val course = ClassTableSelection.detailCourse(
        selected,
        if (readOnly) shown.courses else courses,
        liveCourses,
        viewModel.selectedFromAnotherTerm,
    ) ?: return

    val context = LocalContext.current
    val title = viewModel.detailTitle(course)
    val classroom = viewModel.selectedCourseClassroom
    val timeRange = viewModel.selectedCourseTimeRange
    // The school's changes are read once, as the detail opens, as on iOS.
    val meeting = remember(course, isWithdrawn) { viewModel.selectedMeeting.takeUnless { isWithdrawn } }
    val words = courseChangeWords()
    val locale = LocalConfiguration.current.locales[0]
    val changeRows = remember(course, isWithdrawn, meeting, words, locale) { if (isWithdrawn) emptyList() else viewModel.selectedChangeRows(meeting, words, locale) }
    val assignments = sheetAssignments(viewModel, course.courseNo, readOnly)
    val moodleCourseId = remember(course.courseNo, moodleIds) { viewModel.moodleCourseIdFor(course) }
    LaunchedEffect(moodleCourseId, showsMoodle) {
        moodleViewModel.bind(moodleCourseId.takeIf { showsMoodle }, course.courseNo)
    }
    val store by moodleViewModel.store.collectAsStateWithLifecycle()
    var renaming by rememberSaveable { mutableStateOf(false) }
    // Offered only when the school has a syllabus with something in it: a hand-added course, one
    // whose fetch failed or one whose syllabus is blank shows no button. Public, so someone
    // else's course has one too.
    val term = viewModel.selectedCourseTerm
    val teachingLabels = syllabusTeachingLabels()
    // The language too: the course service answers in the app's, and a blank syllabus in one may
    // have content in the other.
    val locales = LocalConfiguration.current.locales
    var syllabusShown by remember(term, course.courseNo, locales) { mutableStateOf(false) }
    LaunchedEffect(term, course.courseNo, locales) {
        syllabusShown = runCatching { viewModel.syllabusFor(course, term) }
            .getOrNull()?.hasContent(teachingLabels) == true
    }

    val sheetScroll = remember(scrollState) { SheetContentScroll(scrollState) }
    // Centred and held to a readable width on a tablet or in landscape.
    LocationCardHost { host ->
        Box(
            modifier = Modifier.fillMaxSize().then(host).then(sheetScroll.modifier).verticalScroll(scrollState),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(top = 4.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                CourseDetailContent(
                    course = course, title = title, isWithdrawn = isWithdrawn,
                    classroom = classroom,
                    timeRange = timeRange,
                    assignments = assignments,
                    onRename = if (canRename) ({ renaming = true }) else null,
                    onOpenSyllabus = if (syllabusShown) ({ onOpenRoute(CourseSyllabusRoutes.syllabus(term, course.courseNo)) }) else null,
                    onOpenInMoodle = moodleCourseId?.takeIf { showsMoodle }?.let { id -> { openCourseInMoodle(context, id) } },
                    onOpenAssignment = { PenPalAssignmentRoutes.forRow(it, shown.person?.id, moodleCourseId)?.let(onOpenRoute) },
                    meeting = meeting,
                    changeRows = changeRows,
                )
                val current = store
                if (showsMoodle && moodleCourseId != null && current != null && current.courseId == moodleCourseId) {
                    MoodleCourseSection(current, browserPreference, onOpenRoute)
                }
            }
        }
    }

    if (renaming && canRename) {
        CourseRenameDialog(viewModel = viewModel, course = course, onDismiss = { renaming = false })
    }
}

/**
 * What the sheet lists of [courseNo]: the user's own unfinished assignments, or on someone else's
 * class table ([readOnly]) a pen pal's unfinished ones of the term on screen, which open their own
 * page and never Moodle; none on an imported class table.
 */
@Composable
private fun sheetAssignments(viewModel: ClassTableViewModel, courseNo: String, readOnly: Boolean): List<Assignment> {
    val outstanding by viewModel.outstandingAssignments.collectAsStateWithLifecycle()
    val penPal by viewModel.penPalAssignments.collectAsStateWithLifecycle()
    return remember(outstanding, penPal, courseNo, readOnly) {
        if (readOnly) penPal.listed(courseNo) else outstanding.filter { it.courseNo == courseNo }.sortedByDueDate()
    }
}

/** Everything above the Moodle section. */
@Composable
internal fun CourseDetailContent(
    course: Course,
    title: String,
    classroom: String,
    timeRange: String?,
    assignments: List<Assignment>,
    /** Null on someone else's class table, which offers no rename. */
    onRename: (() -> Unit)?,
    /** Null for a course with no Moodle course of the user's. */
    onOpenInMoodle: (() -> Unit)?,
    /** Opens the course's syllabus; null for a course with none to show. */
    onOpenSyllabus: (() -> Unit)? = null,
    /** Opens an incomplete assignment's page, full screen. */
    onOpenAssignment: (Assignment) -> Unit = {},
    /** The shown day's meeting as the school changed it, which the cards show; null for the timetable's. */
    meeting: ClassSlot? = null,
    /** The 課程異動 list's days; none for a detail opened without a date. */
    changeRows: List<CourseChangeRow> = emptyList(),
    /** Whether the student withdrew from it in the second round, which a mark under the title says. */
    isWithdrawn: Boolean = false,
) {
    val courseColor = LocalVisualStylePolicy.current.courseAccentColor(
        courseColor = courseColorVibrant(course.courseNo, ownerCourseColor(course.courseNo)),
        tint = courseColorThemed(course.courseNo, ownerCourseColor(course.courseNo)),
    )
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
    }

    if (changeRows.isNotEmpty()) {
        CourseChangesSection(changeRows)
    }

    if (assignments.isNotEmpty()) {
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
}

/**
 * 課程異動: the course's changes on the days ahead, a line each, the day as `M/d (EEEEE)`. As the
 * iPhone's detail sheet.
 */
@Composable
private fun CourseChangesSection(rows: List<CourseChangeRow>) {
    val locale = LocalConfiguration.current.locales[0]
    val dayFormat = remember(locale) { DateTimeFormatter.ofPattern("M/d (EEEEE)", locale) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Text(
            text = stringResource(R.string.course_detail_changes),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.semantics { heading() },
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            rows.forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = row.day.format(dayFormat),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = row.summary,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private fun hourMinute(time: java.time.LocalTime): String = "%02d:%02d".format(time.hour, time.minute)


/**
 * Open course id [moodleCourseId] as every "Open in Moodle" opens a page,
 * through [openMoodlePage]: in the Moodle app where it is installed and the
 * Open Moodle in setting asks for it, else in the TigerDuck browser.
 */
internal fun openCourseInMoodle(context: Context, moodleCourseId: Int) {
    openMoodlePage(context, MoodlePage.course(moodleCourseId))
}
