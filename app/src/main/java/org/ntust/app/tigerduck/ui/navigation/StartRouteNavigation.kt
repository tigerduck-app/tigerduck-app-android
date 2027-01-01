// Opens what was asked for from outside the page on screen: by a widget, a notification or a link.

package org.ntust.app.tigerduck.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.navigation.NavHostController
import org.ntust.app.tigerduck.ui.screen.penpals.PenPalRoutes

/**
 * Opens [target] from outside the app, a widget or a notification: a tab as the bottom bar opens
 * it, so a page pushed over it is cleared rather than covered by a second copy of the tab. The pen
 * pal requests open over the pen pals, where their back button leads.
 */
internal fun NavHostController.openStartRoute(target: String, tabRoutes: Set<String>, firstTab: String, tabTap: TabTap) {
    // As the bottom bar does: navigating to the page on screen pops it before singleTop applies,
    // which rebuilds the tab, or closes a mail being written without offering to save it.
    if (currentBackStackEntry?.destination?.route == target) return
    if (target == PenPalRoutes.REQUESTS) openStartRoute(Screen.PenPals.route, tabRoutes, firstTab, tabTap)
    if (target in tabRoutes) {
        navigateToTab(target, firstTab, tabTap)
    } else {
        navigateToStartRoute(target)
    }
}

/**
 * The class table widget draws the user's own class table, so each start from it, a
 * [startRoute] that opens the class table, shows that one with [showOwnClassTable].
 */
@Composable
internal fun ShowOwnClassTableFromWidget(startRoute: String?, showOwnClassTable: () -> Unit) {
    val latest by rememberUpdatedState(showOwnClassTable)
    LaunchedEffect(startRoute) {
        if (startRoute == Screen.ClassTable.route) latest()
    }
}
