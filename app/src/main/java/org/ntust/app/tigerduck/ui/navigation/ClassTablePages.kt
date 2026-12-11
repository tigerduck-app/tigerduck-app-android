package org.ntust.app.tigerduck.ui.navigation

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.navArgument
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.PenPalPageRoutes
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.PenPalSwitchesScreen
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.PenPalSwitchesViewModel
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableListScreen

/**
 * The class table list, opened from the class table's settings, and a pen pal's page, which it
 * opens. The list's own row is named [userName], and renames the own nickname while the student
 * is signed in, with [studentId] as its placeholder.
 */
internal fun NavGraphBuilder.classTablePages(navController: NavController, userName: String, studentId: String?) {
    page(Screen.ClassTableList.route) {
        ClassTableListScreen(
            userName = userName,
            studentId = studentId,
            onBack = { navController.popBackStack() },
            onOpenPenPal = { id -> navController.navigate(PenPalPageRoutes.page(id)) { launchSingleTop = true } },
        )
    }
    page(PenPalPageRoutes.PAGE, arguments = listOf(navArgument(PenPalSwitchesViewModel.ARG_ID) { type = NavType.StringType })) { entry ->
        PenPalSwitchesScreen(onBack = { navController.popIfTop(entry) }, onGone = { navController.popIfTop(entry) })
    }
}
