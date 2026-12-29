package org.ntust.app.tigerduck.ui.navigation

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.navArgument
import kotlinx.coroutines.flow.StateFlow
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.PenPalListScreen
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.PenPalPageRoutes
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.PenPalSwitchesScreen
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.PenPalSwitchesViewModel
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableListScreen

/**
 * The class table list and the pen pals', opened from the class table's settings, and a pen pal's
 * page, which either opens. The list's own row is named [ownName], read as a flow so a new own nickname shows on the
 * list on screen, and renames the own nickname while there is one, with [studentId] as the
 * placeholder.
 */
internal fun NavGraphBuilder.classTablePages(navController: NavController, ownName: StateFlow<String?>, studentId: () -> String?) {
    page(Screen.ClassTableList.route) {
        ClassTableListScreen(
            ownName = ownName,
            studentId = studentId,
            onBack = { navController.popBackStack() },
            onOpenPenPal = navController::openPenPal,
        )
    }
    page(Screen.PenPalList.route) {
        PenPalListScreen(onBack = { navController.popBackStack() }, onOpenPenPal = navController::openPenPal)
    }
    page(PenPalPageRoutes.PAGE, arguments = listOf(navArgument(PenPalSwitchesViewModel.ARG_ID) { type = NavType.StringType })) { entry ->
        PenPalSwitchesScreen(onBack = { navController.popIfTop(entry) }, onGone = { navController.popIfTop(entry) })
    }
}

/**
 * Opens the pen pal [id]'s page, only while a list of pen pals is on top: a second tap, or one
 * the list takes as it slides away, opens nothing, so each page is one pen pal's for good.
 */
internal fun NavController.openPenPal(id: String) {
    if (currentBackStackEntry?.destination?.route !in listOf(Screen.ClassTableList.route, Screen.PenPalList.route)) return
    navigate(PenPalPageRoutes.page(id))
}
