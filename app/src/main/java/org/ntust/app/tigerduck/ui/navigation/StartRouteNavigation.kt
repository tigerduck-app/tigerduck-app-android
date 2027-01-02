// Opens what was asked for from outside the page on screen: by a widget, a notification or a link.

package org.ntust.app.tigerduck.ui.navigation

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
 * What a start at [target] does to the class table as it opens, for [followLink]: only then, as a page
 * that keeps its user, an editor with changes, keeps the class table as it was too. The class table
 * widget draws the user's own class table, so each start that opens it shows that one with [showOwn],
 * and then the import of the share code a link came with, [openSharedLink], if one did. That one is
 * taken with any [target], and dropped with another: the link that came after it wins.
 */
internal fun classTableStart(target: String, showOwn: () -> Unit, openSharedLink: (() -> Unit)?): () -> Unit = {
    if (target == Screen.ClassTable.route) {
        showOwn()
        openSharedLink?.invoke()
    }
}
