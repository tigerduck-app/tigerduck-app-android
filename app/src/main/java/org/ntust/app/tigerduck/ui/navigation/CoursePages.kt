package org.ntust.app.tigerduck.ui.navigation

import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.navArgument
import kotlinx.coroutines.flow.StateFlow
import org.ntust.app.tigerduck.mail.ComposeMode
import org.ntust.app.tigerduck.mail.MailRoutes
import org.ntust.app.tigerduck.ui.screen.classtable.CourseSyllabusRoutes
import org.ntust.app.tigerduck.ui.screen.classtable.CourseSyllabusScreen
import org.ntust.app.tigerduck.ui.screen.classtable.OpenedCourseRoutes
import org.ntust.app.tigerduck.ui.screen.classtable.OpenedCourseScreen
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.PenPalAssignmentRoutes
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.PenPalAssignmentScreen
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.ShownPenPalAssignments
import org.ntust.app.tigerduck.ui.screen.coursemoodle.AssignmentCourseOpening
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodleAnnouncementScreen
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodleAnnouncementsScreen
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodleAssignmentScreen
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodleAssignmentsScreen
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodleCourseViewModel
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodleDiscussionScreen
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodleForumScreen
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodleForumsScreen
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodleGradesScreen
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodleMaterialsScreen
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodleMemberScreen
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodleMembersScreen
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodlePageTextScreen
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodleRoutes
import org.ntust.app.tigerduck.ui.screen.inbox.MarksAnnouncementRead
import org.ntust.app.tigerduck.ui.screen.inbox.MarksAssignmentRead

/**
 * The pages the course sheet opens, full screen in the app's navigation, over the page the sheet is
 * on (see CourseDetailSheet): the syllabus, a pen pal's assignment, of those the class table shows
 * ([penPalAssignments]), and the Moodle pages. A member's email opens the School Mail compose, a
 * page of the same navigation.
 */
internal fun NavGraphBuilder.coursePages(
    navController: NavController,
    penPalAssignments: StateFlow<ShownPenPalAssignments>,
    browserPreference: () -> String,
) {
    page(
        CourseSyllabusRoutes.SYLLABUS,
        arguments = listOf(
            navArgument(CourseSyllabusRoutes.ARG_SEMESTER) { type = NavType.StringType },
            navArgument(CourseSyllabusRoutes.ARG_COURSE_NO) { type = NavType.StringType },
        ),
    ) { entry ->
        CourseSyllabusScreen(browserPreference = browserPreference(), onBack = { navController.popIfTop(entry) })
    }
    page(
        PenPalAssignmentRoutes.ASSIGNMENT,
        arguments = listOf(
            navArgument(PenPalAssignmentRoutes.ARG_PERSON_ID) { type = NavType.StringType },
            navArgument(PenPalAssignmentRoutes.ARG_SEMESTER) { type = NavType.StringType },
            navArgument(PenPalAssignmentRoutes.ARG_COURSE_NO) { type = NavType.StringType },
            navArgument(PenPalAssignmentRoutes.ARG_ASSIGNMENT_ID) { type = NavType.LongType },
        ),
    ) { entry ->
        PenPalAssignmentScreen(
            personId = entry.arguments?.getString(PenPalAssignmentRoutes.ARG_PERSON_ID).orEmpty(),
            semester = entry.arguments?.getString(PenPalAssignmentRoutes.ARG_SEMESTER).orEmpty(),
            courseNo = entry.arguments?.getString(PenPalAssignmentRoutes.ARG_COURSE_NO).orEmpty(),
            assignmentId = entry.arguments?.getLong(PenPalAssignmentRoutes.ARG_ASSIGNMENT_ID) ?: 0,
            onBack = { navController.popIfTop(entry) },
            assignments = penPalAssignments,
        )
    }
    inboxPage(navController)
    moodleReadingPages(navController, browserPreference)
    moodleRecordPages(navController, browserPreference)
}

/** From [entry], a page the course sheet led to, back to the page the sheet is on, which shows it again. */
internal fun NavController.popToCourse(entry: NavBackStackEntry) {
    if (currentBackStackEntry?.id != entry.id) return
    while (currentDestination?.route.orEmpty().startsWith(MoodleRoutes.PAGES)) if (!popBackStack()) return
}

private fun moodleCourseArg() = navArgument(MoodleCourseViewModel.ARG_COURSE_ID) { type = NavType.IntType }

/** The course's posts and files on Moodle: its announcements, materials and forums. */
private fun NavGraphBuilder.moodleReadingPages(navController: NavController, browserPreference: () -> String) {
    val openRoute: (String) -> Unit = { navController.navigate(it) }
    val moodleCourseArg = moodleCourseArg()
    page(MoodleRoutes.ANNOUNCEMENTS, arguments = listOf(moodleCourseArg)) { entry ->
        MoodleAnnouncementsScreen(
            onBack = { navController.popIfTop(entry) },
            onOpenRoute = openRoute,
        )
    }
    page(
        MoodleRoutes.ANNOUNCEMENT,
        arguments = listOf(
            moodleCourseArg,
            navArgument(MoodleRoutes.ARG_DISCUSSION_ID) { type = NavType.IntType },
        ),
    ) { entry ->
        MarksAnnouncementRead(entry.arguments?.getInt(MoodleRoutes.ARG_DISCUSSION_ID) ?: 0)
        MoodleAnnouncementScreen(
            discussionId = entry.arguments?.getInt(MoodleRoutes.ARG_DISCUSSION_ID) ?: 0,
            browserPreference = browserPreference(),
            onBack = { navController.popIfTop(entry) },
            onOpenRoute = openRoute,
        )
    }
    page(MoodleRoutes.MATERIALS, arguments = listOf(moodleCourseArg)) { entry ->
        MoodleMaterialsScreen(
            browserPreference = browserPreference(),
            onBack = { navController.popIfTop(entry) },
            onOpenRoute = openRoute,
        )
    }
    page(
        MoodleRoutes.PAGE_TEXT,
        arguments = listOf(
            moodleCourseArg,
            navArgument(MoodleRoutes.ARG_SECTION_ID) { type = NavType.IntType },
            navArgument(MoodleRoutes.ARG_MODULE_ID) { type = NavType.IntType },
        ),
    ) { entry ->
        MoodlePageTextScreen(
            sectionId = entry.arguments?.getInt(MoodleRoutes.ARG_SECTION_ID) ?: 0,
            moduleId = entry.arguments?.getInt(MoodleRoutes.ARG_MODULE_ID) ?: 0,
            browserPreference = browserPreference(),
            onBack = { navController.popIfTop(entry) },
        )
    }
    page(MoodleRoutes.FORUMS, arguments = listOf(moodleCourseArg)) { entry ->
        MoodleForumsScreen(
            onBack = { navController.popIfTop(entry) },
            onOpenRoute = openRoute,
        )
    }
    val moodleForumArg = navArgument(MoodleRoutes.ARG_FORUM_ID) { type = NavType.IntType }
    page(MoodleRoutes.FORUM, arguments = listOf(moodleCourseArg, moodleForumArg)) { entry ->
        MoodleForumScreen(
            forumId = entry.arguments?.getInt(MoodleRoutes.ARG_FORUM_ID) ?: 0,
            onBack = { navController.popIfTop(entry) },
            onOpenRoute = openRoute,
        )
    }
    page(
        MoodleRoutes.DISCUSSION,
        arguments = listOf(
            moodleCourseArg,
            moodleForumArg,
            navArgument(MoodleRoutes.ARG_DISCUSSION_ID) { type = NavType.IntType },
        ),
    ) { entry ->
        MoodleDiscussionScreen(
            forumId = entry.arguments?.getInt(MoodleRoutes.ARG_FORUM_ID) ?: 0,
            discussionId = entry.arguments?.getInt(MoodleRoutes.ARG_DISCUSSION_ID) ?: 0,
            browserPreference = browserPreference(),
            onBack = { navController.popIfTop(entry) },
        )
    }
}

/** What Moodle keeps of the student in the course: their assignments, their grades and the course's members. */
private fun NavGraphBuilder.moodleRecordPages(navController: NavController, browserPreference: () -> String) {
    val openRoute: (String) -> Unit = { navController.navigate(it) }
    val moodleCourseArg = moodleCourseArg()
    page(MoodleRoutes.ASSIGNMENTS, arguments = listOf(moodleCourseArg)) { entry ->
        MoodleAssignmentsScreen(
            onBack = { navController.popIfTop(entry) },
            onOpenRoute = openRoute,
        )
    }
    page(
        MoodleRoutes.ASSIGNMENT,
        arguments = listOf(
            moodleCourseArg,
            navArgument(MoodleRoutes.ARG_ASSIGNMENT_ID) { type = NavType.StringType },
        ),
    ) { entry ->
        MarksAssignmentRead(entry.arguments?.getString(MoodleRoutes.ARG_ASSIGNMENT_ID))
        MoodleAssignmentScreen(
            browserPreference = browserPreference(),
            onBack = { navController.popIfTop(entry) },
            openCourse = AssignmentCourseOpening.BackToCourse { navController.popToCourse(entry) },
        )
    }
    page(MoodleRoutes.GRADES, arguments = listOf(moodleCourseArg)) { entry ->
        MoodleGradesScreen(
            browserPreference = browserPreference(),
            onBack = { navController.popIfTop(entry) },
            onOpenRoute = openRoute,
        )
    }
    page(
        OpenedCourseRoutes.COURSE,
        arguments = listOf(
            moodleCourseArg,
            navArgument(OpenedCourseRoutes.ARG_SEMESTER) { type = NavType.StringType },
            navArgument(OpenedCourseRoutes.ARG_COURSE_NO) { type = NavType.StringType },
            navArgument(OpenedCourseRoutes.ARG_NAME) { type = NavType.StringType; defaultValue = "" },
        ),
    ) { entry ->
        OpenedCourseScreen(
            semester = entry.arguments?.getString(OpenedCourseRoutes.ARG_SEMESTER).orEmpty(),
            browserPreference = browserPreference(),
            onBack = { navController.popIfTop(entry) },
            onOpenRoute = openRoute,
        )
    }
    page(MoodleRoutes.MEMBERS, arguments = listOf(moodleCourseArg)) { entry ->
        MoodleMembersScreen(
            onBack = { navController.popIfTop(entry) },
            onOpenRoute = openRoute,
        )
    }
    page(
        MoodleRoutes.MEMBER,
        arguments = listOf(
            moodleCourseArg,
            navArgument(MoodleRoutes.ARG_MEMBER_ID) { type = NavType.IntType },
        ),
    ) { entry ->
        MoodleMemberScreen(
            memberId = entry.arguments?.getInt(MoodleRoutes.ARG_MEMBER_ID) ?: 0,
            onBack = { navController.popIfTop(entry) },
            onComposeSchoolMail = { address ->
                navController.navigate(MailRoutes.compose(ComposeMode.NEW, to = address))
            },
            onOpenRoute = openRoute,
        )
    }
}
