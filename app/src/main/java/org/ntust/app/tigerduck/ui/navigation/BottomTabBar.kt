package org.ntust.app.tigerduck.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.ui.haptics.HapticScenario
import org.ntust.app.tigerduck.ui.haptics.Haptics
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableSwitcherEntry
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableSwitcherMenuItems

/**
 * What the bottom bar's tabs do besides showing which one is open. A tap opens a tab's page
 * ([openTab]). The class table tab's long press opens its switcher ([showSwitcher]), whose rows
 * [chooseClassTable] picks, and its double tap steps through the class tables
 * ([classTableDoubleTapped], true when the one shown changed).
 */
internal class TabBarActions(
    val openTab: (route: String) -> Unit,
    val showSwitcher: (Boolean) -> Unit,
    val chooseClassTable: (ClassTableSwitcherEntry.Choice) -> Unit,
    val classTableDoubleTapped: () -> Boolean,
)

/**
 * The bottom bar: [tabs] in the user's order, with More last, the one [currentRoute] belongs to
 * selected ([selectedTabRoute]). The class table tab holds its switcher, open while
 * [switcherOpen], listing [switcher].
 */
@Composable
internal fun BottomTabBar(
    tabs: List<AppFeature>,
    currentRoute: String?,
    switcher: List<List<ClassTableSwitcherEntry>>,
    switcherOpen: Boolean,
    actions: TabBarActions,
) {
    val context = LocalContext.current
    val selected = selectedTabRoute(currentRoute)
    NavigationBar {
        tabs.forEach { feature ->
            val route = feature.toRoute()
            NavigationBarItem(
                icon = {
                    Box {
                        Icon(feature.icon, contentDescription = stringResource(feature.displayNameRes))
                        if (route == Screen.ClassTable.route) ClassTableTabMenu(switcher, switcherOpen, actions)
                    }
                },
                modifier = Modifier.tabGestures(route, currentRoute, actions),
                label = {
                    Text(
                        text = stringResource(feature.shortDisplayNameRes),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                    )
                },
                alwaysShowLabel = true,
                selected = selected == route,
                onClick = {
                    if (currentRoute == route) return@NavigationBarItem
                    Haptics.perform(context, HapticScenario.TabSwitch)
                    actions.openTab(route)
                },
            )
        }
    }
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

/** The class table tab's long press and double tap; none on the other tabs. */
@Composable
private fun Modifier.tabGestures(route: String, currentRoute: String?, actions: TabBarActions): Modifier {
    if (route != Screen.ClassTable.route) return this
    val context = LocalContext.current
    return classTableTabGestures(
        isShowingClassTable = { currentRoute == route },
        onLongPress = {
            Haptics.perform(context, HapticScenario.ClassTableLongPress)
            actions.showSwitcher(true)
        },
        onDoubleTap = {
            if (actions.classTableDoubleTapped()) Haptics.perform(context, HapticScenario.TabSwitch)
        },
        longPressLabel = stringResource(R.string.a11y_class_table_switch),
    )
}
