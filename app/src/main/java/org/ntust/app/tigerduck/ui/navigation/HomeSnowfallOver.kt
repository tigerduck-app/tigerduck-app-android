package org.ntust.app.tigerduck.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.ui.component.rememberAppClockVersion
import org.ntust.app.tigerduck.ui.screen.home.snow.HomeSnowBankFade
import org.ntust.app.tigerduck.ui.screen.home.snow.HomeSnowViewModel
import org.ntust.app.tigerduck.ui.screen.home.snow.HomeSnowfall
import org.ntust.app.tigerduck.ui.screen.home.snow.homeSnowing

/**
 * [content], [navController]'s pages with the bottom bar, under the snow that falls from Home while
 * the portal turns it on ([HomeSnowfall]), over the pages opened from Home too ([homeShows]).
 */
@Composable
internal fun HomeSnowfallOver(navController: NavController, content: @Composable () -> Unit) {
    val clockVersion by rememberAppClockVersion()
    HomeSnowfallOver(navController, homeSnowing(clockVersion, hiltViewModel<HomeSnowViewModel>()), content)
}

/** The same with whether it snows ([snowing]) handed in, for its test. */
@Composable
internal fun HomeSnowfallOver(navController: NavController, snowing: Boolean, content: @Composable () -> Unit) {
    val fade = remember { HomeSnowBankFade() }
    val latestSnowing by rememberUpdatedState(snowing)
    val onHome = rememberOnHome(navController) { from -> if (latestSnowing) fade.leave(from) }
    HomeSnowfall(onHome, snowing, fade, content)
}

/**
 * Whether Home shows, or a page opened over it: [homeShows] for the page on screen, kept with each
 * page so a return to it, or the system rebuilding the app on it, still knows. [onLeave] hears the
 * page the app left Home from, as it does.
 */
@Composable
private fun rememberOnHome(navController: NavController, onLeave: (from: String?) -> Unit): Boolean {
    var onHome by remember { mutableStateOf(false) }
    val latestOnLeave by rememberUpdatedState(onLeave)
    DisposableEffect(navController) {
        var page: String? = null
        val listener = NavController.OnDestinationChangedListener { controller, destination, _ ->
            val entry = controller.currentBackStackEntry
            val shows = homeShows(destination.route) ?: entry.keptOverHome(otherwise = onHome)
            if (onHome && !shows) latestOnLeave(page)
            onHome = shows
            page = entry?.id
        }
        navController.addOnDestinationChangedListener(listener)
        onDispose { navController.removeOnDestinationChangedListener(listener) }
    }
    return onHome
}

/** Whether this page was opened over Home: as it was first seen, which is [otherwise] the first time. */
private fun NavBackStackEntry?.keptOverHome(otherwise: Boolean): Boolean {
    val kept = this?.savedStateHandle ?: return otherwise
    return kept[OVER_HOME] ?: otherwise.also { kept[OVER_HOME] = it }
}

/**
 * Whether the page at [route] is Home, true, or another of the app's features, false, More, Settings
 * and what a notification opens of School Mail and the bulletins included. Null for a page opened
 * over one of either, which is where it was opened: iOS keeps those on the tab's own stack.
 */
internal fun homeShows(route: String?): Boolean? = when (route) {
    Screen.Home.route -> true
    in FEATURE_ROUTES -> false
    else -> null
}

private val FEATURE_ROUTES: Set<String?> = AppFeature.entries.map { it.toRoute() }.toSet() +
    setOf("placeholder/{feature}", Screen.AnnouncementDetail.route, Screen.SchoolMailMessage.route)

private const val OVER_HOME = "homeSnowOverHome"
