package org.ntust.app.tigerduck.ui.navigation

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import kotlinx.coroutines.flow.StateFlow
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableListScreen
import org.ntust.app.tigerduck.ui.screen.penpals.PenPalRoutes

/**
 * The class table list, opened from the class table's settings, whose pen pals' rows open their
 * pages ([penPalPages]). The list's own row is named [ownName], read as a flow so a new own nickname
 * shows on the list on screen, and renames the own nickname while there is one, with [studentId] as
 * the placeholder.
 */
internal fun NavGraphBuilder.classTablePages(navController: NavController, ownName: StateFlow<String?>, studentId: () -> String?) {
    page(Screen.ClassTableList.route) { entry ->
        ClassTableListScreen(
            ownName = ownName,
            studentId = studentId,
            onBack = { navController.popBackStack() },
            onOpenPenPal = { navController.openFrom(entry, PenPalRoutes.page(it)) },
        )
    }
}
