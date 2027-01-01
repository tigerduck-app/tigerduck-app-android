package org.ntust.app.tigerduck.ui.navigation

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.navArgument
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.ui.screen.classtable.ClassTableViewModel
import org.ntust.app.tigerduck.ui.screen.coursemoodle.AssignmentCourseOpening
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodleAssignmentScreen
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodleRoutes
import org.ntust.app.tigerduck.ui.screen.inbox.MarksAssignmentRead

/** An assignment's page opened from Home, the calendar or a reminder, whose course name opens the course's [sheet] over it. */
internal fun NavGraphBuilder.assignmentPage(
    navController: NavController,
    sheet: CourseSheet,
    classTable: ClassTableViewModel,
    browserPreference: () -> String,
) {
    page(
        Screen.Assignment.route,
        arguments = listOf(navArgument(MoodleRoutes.ARG_ASSIGNMENT_ID) { type = NavType.StringType }),
    ) { entry ->
        MarksAssignmentRead(entry.arguments?.getString(MoodleRoutes.ARG_ASSIGNMENT_ID))
        MoodleAssignmentScreen(
            browserPreference = browserPreference(),
            onBack = { navController.popBackStack() },
            openCourse = AssignmentCourseOpening.OverPage { course, term ->
                val (weekday, periodId) = firstMeeting(course)
                classTable.selectCourse(course, weekday, periodId, ownTerm = term)
            },
        )
        CourseDetailSheetOn(sheet, classTable, entry)
    }
}

/** The weekday and period the details of [course] open on, its first class of the week; no period for one without class times. */
internal fun firstMeeting(course: Course): Pair<Int, String> {
    val (weekday, periods) = course.schedule.filterValues { it.isNotEmpty() }.minByOrNull { it.key } ?: return 1 to ""
    return weekday to periods.first()
}
