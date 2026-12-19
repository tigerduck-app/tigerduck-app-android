package org.ntust.app.tigerduck.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableSwitcherEntry
import org.ntust.app.tigerduck.ui.screen.evaluation.EvaluationDotViewModel
import org.ntust.app.tigerduck.ui.screen.evaluation.dotTab
import org.ntust.app.tigerduck.ui.screen.more.MoreScreen

/**
 * The app's bottom bar: [BottomTabBar] with the red dot of a course evaluation left to fill on its
 * tab, or on More's ([dotTab]). The dot is read here, so the bar itself needs no view model and
 * renders alone in its tests.
 */
@Composable
internal fun AppBottomTabBar(
    navController: NavController,
    tabs: List<AppFeature>,
    switcher: List<List<ClassTableSwitcherEntry>>,
    switcherOpen: Boolean,
    leaveGuard: LeaveGuard,
    actions: TabBarActions,
) {
    val dot by hiltViewModel<EvaluationDotViewModel>().shows.collectAsStateWithLifecycle()
    BottomTabBar(navController, tabs, switcher, switcherOpen, leaveGuard, actions, dotTab = if (dot) dotTab(tabs) else null)
}

/** The More page, with the course evaluation card's red dot read here, as for [AppBottomTabBar]. */
@Composable
internal fun MorePage(navController: NavController) {
    val dot by hiltViewModel<EvaluationDotViewModel>().shows.collectAsStateWithLifecycle()
    MoreScreen(navController, evaluationDot = dot)
}
