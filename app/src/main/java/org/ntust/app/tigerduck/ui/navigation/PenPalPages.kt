package org.ntust.app.tigerduck.ui.navigation

import androidx.compose.runtime.CompositionLocalProvider
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.navArgument
import org.ntust.app.tigerduck.ui.screen.penpals.PenPalBlockedScreen
import org.ntust.app.tigerduck.ui.screen.penpals.PenPalPageNavigation
import org.ntust.app.tigerduck.ui.screen.penpals.PenPalPageScreen
import org.ntust.app.tigerduck.ui.screen.penpals.PenPalReportScreen
import org.ntust.app.tigerduck.ui.screen.penpals.PenPalRequestsScreen
import org.ntust.app.tigerduck.ui.screen.penpals.PenPalRoutes
import org.ntust.app.tigerduck.ui.screen.penpals.PenPalSharedAssignmentScreen
import org.ntust.app.tigerduck.ui.screen.penpals.PenPalsNavigation
import org.ntust.app.tigerduck.ui.screen.penpals.PenPalsScreen

/**
 * The pen pals page and what it opens, a pen pal's own page among them, which the class table list
 * opens too. [showCode] shows the student's own QR code over the page, [scan] the scanner, and
 * [openClassTable] goes to the class table page. A report with text in it asks first before
 * [leaveGuard] lets the app away from it.
 */
internal fun NavGraphBuilder.penPalPages(
    navController: NavController,
    leaveGuard: LeaveGuard,
    showCode: () -> Unit,
    scan: () -> Unit,
    openSignIn: () -> Unit,
    openClassTable: () -> Unit,
) {
    page(Screen.PenPals.route) { entry ->
        PenPalsScreen(
            PenPalsNavigation(
                openPenPal = { navController.openFrom(entry, PenPalRoutes.page(it)) },
                openRequests = { navController.openFrom(entry, PenPalRoutes.REQUESTS) },
                openBlocked = { navController.openFrom(entry, PenPalRoutes.BLOCKED) },
                showCode = showCode,
                scan = scan,
                openSignIn = openSignIn,
            ),
        )
    }
    page(PenPalRoutes.REQUESTS) { entry ->
        PenPalRequestsScreen(
            onBack = { navController.popIfTop(entry) },
            onReport = { studentId, name -> navController.openFrom(entry, PenPalRoutes.report(studentId, name)) },
        )
    }
    page(PenPalRoutes.BLOCKED) { entry -> PenPalBlockedScreen(onBack = { navController.popIfTop(entry) }) }
    page(
        PenPalRoutes.REPORT,
        arguments = listOf(
            navArgument(PenPalRoutes.ARG_STUDENT_ID) { type = NavType.StringType },
            navArgument(PenPalRoutes.ARG_NAME) { type = NavType.StringType; nullable = true },
        ),
    ) { entry ->
        CompositionLocalProvider(LocalLeaveGuard provides leaveGuard) { PenPalReportScreen(onBack = { navController.popIfTop(entry) }) }
    }
    page(PenPalRoutes.PAGE, arguments = listOf(navArgument(PenPalRoutes.ARG_ID) { type = NavType.StringType })) { entry ->
        val id = entry.arguments?.getString(PenPalRoutes.ARG_ID).orEmpty()
        PenPalPageScreen(
            PenPalPageNavigation(
                back = { navController.popIfTop(entry) },
                showClassTable = openClassTable,
                openAssignment = { navController.openFrom(entry, PenPalRoutes.assignment(id, it.semester, it.courseNo, it.id)) },
                report = { studentId, name -> navController.openFrom(entry, PenPalRoutes.report(studentId, name)) },
            ),
        )
    }
    page(
        PenPalRoutes.ASSIGNMENT,
        arguments = listOf(
            navArgument(PenPalRoutes.ARG_ID) { type = NavType.StringType },
            navArgument(PenPalRoutes.ARG_SEMESTER) { type = NavType.StringType },
            navArgument(PenPalRoutes.ARG_COURSE_NO) { type = NavType.StringType },
            navArgument(PenPalRoutes.ARG_ASSIGNMENT_ID) { type = NavType.LongType },
        ),
    ) { entry ->
        PenPalSharedAssignmentScreen(
            semester = entry.arguments?.getString(PenPalRoutes.ARG_SEMESTER).orEmpty(),
            courseNo = entry.arguments?.getString(PenPalRoutes.ARG_COURSE_NO).orEmpty(),
            assignmentId = entry.arguments?.getLong(PenPalRoutes.ARG_ASSIGNMENT_ID) ?: 0,
            onBack = { navController.popIfTop(entry) },
        )
    }
}

/**
 * Opens [route] from [entry]'s page, only while that page is on top: a second tap, or one the page
 * takes as it slides away, opens nothing.
 */
internal fun NavController.openFrom(entry: NavBackStackEntry, route: String) {
    if (currentBackStackEntry?.id == entry.id) navigate(route)
}
