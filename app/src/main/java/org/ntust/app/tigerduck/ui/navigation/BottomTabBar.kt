package org.ntust.app.tigerduck.ui.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import androidx.navigation.compose.currentBackStackEntryAsState
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.ui.haptics.HapticScenario
import org.ntust.app.tigerduck.ui.haptics.Haptics
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableSwitcherEntry
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableSwitcherMenuItems
import org.ntust.app.tigerduck.ui.screen.evaluation.EvaluationDotted

/**
 * What the bottom bar's tabs do besides showing which one is open. A tap opens a tab's page
 * ([openTab]). The class table tab's long press opens its switcher ([showSwitcher]), whose rows
 * [chooseClassTable] picks, and its double tap steps through the class tables
 * ([classTableDoubleTapped], true when the one shown changed). Home's long press opens a menu that
 * offers the scanner ([scan]), and More's one that offers Settings ([openSettings]), as on iOS
 * (tigerduck-app#1138). The bar makes a row's choice once the page on screen lets go, as a tap does.
 */
internal class TabBarActions(
    val openTab: (route: String) -> Unit,
    val showSwitcher: (Boolean) -> Unit,
    val chooseClassTable: (ClassTableSwitcherEntry.Choice) -> Unit,
    val classTableDoubleTapped: () -> Boolean,
    val scan: () -> Unit,
    val openSettings: () -> Unit,
)

/**
 * Settings in the menu of More's long press: on the More tab, as iOS opens it (ContentView.swift:272-278,
 * MoreView.swift:18-24): the More tab as its tap opens it, through [goToTab], with any page over it
 * gone, then Settings over it, as More's gear opens it. On the More page, Settings opens over it
 * as it is, scrolled where it was, as a tap on that tab changes nothing. Nothing when Settings is
 * on screen already, the one the signed-out lock opens over its page included.
 */
internal fun NavController.openSettingsOnMore(goToTab: (route: String) -> Unit) {
    when (currentBackStackEntry?.destination?.route) {
        Screen.Settings.route -> return
        Screen.More.route -> Unit
        else -> goToTab(Screen.More.route)
    }
    navigate(Screen.Settings.route)
}

/** The tab the bottom bar shows selected on [route]: a page's own tab, or the one it was opened from. */
internal fun selectedTabRoute(route: String?): String? = when {
    route == Screen.Settings.route || route == Screen.TabEditor.route -> Screen.More.route
    else -> route
}

/**
 * The bottom bar: [tabs] in the user's order, with More last, the one the page on screen belongs
 * to selected ([selectedTabRoute]). The class table tab holds its switcher, open while
 * [switcherOpen], listing [switcher]. What a row of a tab's menu does waits for the page
 * on screen ([navController]'s) to let go, through [leaveGuard]: a mail being written asks whether
 * to save it first, as for a tap, so nothing opens over it, or over a page opened over it, with the
 * mail unasked. Saved or discarded, it closes, under the scanner too. The tab editor's page has none:
 * it slides away there, for the editor's own copy of it.
 */
@Composable
internal fun BottomTabBar(
    navController: NavController,
    tabs: List<AppFeature>,
    switcher: List<List<ClassTableSwitcherEntry>>,
    switcherOpen: Boolean,
    leaveGuard: LeaveGuard,
    actions: TabBarActions,
    /** The tab carrying the red dot of a course evaluation left to fill, or null for none. */
    dotTab: AppFeature? = null,
) {
    val currentRoute = navController.currentBackStackEntryAsState().value?.destination?.route
    val selected = selectedTabRoute(currentRoute)
    val guarded = TabBarActions(
        openTab = actions.openTab,
        showSwitcher = actions.showSwitcher,
        chooseClassTable = { entry -> leaveGuard.leave { actions.chooseClassTable(entry) } },
        classTableDoubleTapped = actions.classTableDoubleTapped,
        scan = {
            val page = navController.currentBackStackEntry
            leaveGuard.leaveOver(closeAsker = { page?.let(navController::popIfTop) }, move = actions.scan)
        },
        openSettings = { leaveGuard.leave(actions.openSettings) },
    )
    // The tab editor draws the bar itself, in this one's place, for features to be dragged onto.
    AnimatedVisibility(
        visible = currentRoute != Screen.TabEditor.route,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
    ) {
        NavigationBar {
            // Each tab keyed by its page, so a reordered tab keeps its own gestures, not its place's.
            tabs.forEach { feature -> key(feature) { Tab(feature, currentRoute, selected, switcher, switcherOpen, guarded, feature == dotTab) } }
        }
    }
}

/** One tab of the bar: [feature]'s icon and label, its gestures, and the class table tab's switcher. */
@Composable
private fun RowScope.Tab(
    feature: AppFeature,
    currentRoute: String?,
    selected: String?,
    switcher: List<List<ClassTableSwitcherEntry>>,
    switcherOpen: Boolean,
    actions: TabBarActions,
    dotted: Boolean,
) {
    val context = LocalContext.current
    val route = feature.toRoute()
    val quick = quickAction(route, actions)
    // Put away as the page changes under it, by a link or a widget.
    var quickOpen by remember(currentRoute) { mutableStateOf(false) }
    NavigationBarItem(
        icon = {
            Box {
                EvaluationDotted(shows = dotted) { TabBarIcon(feature) }
                if (route == Screen.ClassTable.route) ClassTableTabMenu(switcher, switcherOpen, actions)
                if (quick != null) QuickActionMenu(quick, quickOpen, onClose = { quickOpen = false })
            }
        },
        modifier = Modifier.tabGestures(route, currentRoute, actions, quick, openQuick = { quickOpen = true }),
        label = { TabBarLabel(stringResource(feature.shortDisplayNameRes)) },
        alwaysShowLabel = true,
        selected = selected == route,
        onClick = {
            if (currentRoute == route) return@NavigationBarItem
            Haptics.perform(context, HapticScenario.TabSwitch)
            actions.openTab(route)
        },
    )
}

/** A tab's icon on the bar, named for TalkBack: the bar's, and the tab editor's copy of the bar. */
@Composable
internal fun TabBarIcon(feature: AppFeature) {
    Icon(feature.icon, contentDescription = stringResource(feature.displayNameRes))
}

/** A tab's label on the bar, its short name on one line: the bar's, and the tab editor's copy of the bar. */
@Composable
internal fun TabBarLabel(text: String) {
    Text(
        text = text,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
    )
}

/** The class table tab's switcher, on the tab, above it, in the iPhone's order. */
@Composable
private fun ClassTableTabMenu(switcher: List<List<ClassTableSwitcherEntry>>, open: Boolean, actions: TabBarActions) {
    DropdownMenu(
        expanded = open,
        onDismissRequest = { actions.showSwitcher(false) },
        shape = RoundedCornerShape(12.dp),
    ) {
        ClassTableSwitcherMenuItems(switcher) { entry ->
            actions.showSwitcher(false)
            actions.chooseClassTable(entry)
        }
    }
}

/** The one action a long press offers on a tab other than the class table's (iOS TabBarQuickAction). */
private class TabQuickAction(val title: Int, val icon: ImageVector, val run: () -> Unit)

private fun quickAction(route: String, actions: TabBarActions): TabQuickAction? = when (route) {
    Screen.Home.route -> TabQuickAction(R.string.action_scan, Icons.Filled.QrCodeScanner, actions.scan)
    Screen.More.route -> TabQuickAction(R.string.feature_settings, Icons.Filled.Settings, actions.openSettings)
    else -> null
}

/** The menu of a tab's [action], above the tab as the class table tab's switcher is. */
@Composable
private fun QuickActionMenu(action: TabQuickAction, open: Boolean, onClose: () -> Unit) {
    DropdownMenu(expanded = open, onDismissRequest = onClose, shape = RoundedCornerShape(12.dp)) {
        DropdownMenuItem(
            text = { Text(stringResource(action.title)) },
            leadingIcon = { Icon(action.icon, contentDescription = null) },
            onClick = { onClose(); action.run() },
        )
    }
}

/**
 * A tab's long press: the class table tab's, with its double tap, opens its switcher; Home's and
 * More's the menu of their one action, [quick]. None on the other tabs. Each is felt as the class
 * table tab's.
 */
@Composable
private fun Modifier.tabGestures(
    route: String,
    currentRoute: String?,
    actions: TabBarActions,
    quick: TabQuickAction?,
    openQuick: () -> Unit,
): Modifier {
    val context = LocalContext.current
    val longPressed = { action: () -> Unit ->
        Haptics.perform(context, HapticScenario.ClassTableLongPress)
        action()
    }
    return when (route) {
        Screen.ClassTable.route -> classTableTabGestures(
            isShowingClassTable = { currentRoute == route },
            onLongPress = { longPressed { actions.showSwitcher(true) } },
            onDoubleTap = {
                if (actions.classTableDoubleTapped()) Haptics.perform(context, HapticScenario.TabSwitch)
            },
            longPressLabel = stringResource(R.string.a11y_class_table_switch),
        )
        else -> if (quick == null) this else tabLongPress(stringResource(quick.title)) { longPressed(openQuick) }
    }
}
