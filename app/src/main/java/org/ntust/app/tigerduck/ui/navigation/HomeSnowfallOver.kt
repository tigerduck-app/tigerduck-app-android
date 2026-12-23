package org.ntust.app.tigerduck.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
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
 * the portal turns it on ([HomeSnowfall]), over the pages opened from Home too ([homeShows]). [tabs]
 * are the bottom bar's, More aside.
 */
@Composable
internal fun HomeSnowfallOver(navController: NavController, tabs: List<AppFeature>, content: @Composable () -> Unit) {
    val clockVersion by rememberAppClockVersion()
    HomeSnowfallOver(navController, tabs, homeSnowing(clockVersion, hiltViewModel<HomeSnowViewModel>()), content)
}

/** The same with whether it snows ([snowing]) handed in, for its test. */
@Composable
internal fun HomeSnowfallOver(navController: NavController, tabs: List<AppFeature>, snowing: Boolean, content: @Composable () -> Unit) {
    val fade = remember { HomeSnowBankFade() }
    val latestSnowing by rememberUpdatedState(snowing)
    val onHome = rememberOnHome(navController, tabs) { from -> if (latestSnowing) fade.leave(from) }
    HomeSnowfall(onHome, snowing, fade, content)
}

/**
 * Whether Home shows, or a page opened over it: [homeShows] for the page on screen, kept with each
 * page so a return to it, or the system rebuilding the app on it, still knows. [onLeave] hears the
 * page the app left Home from, as it does.
 */
@Composable
private fun rememberOnHome(navController: NavController, tabs: List<AppFeature>, onLeave: (from: String?) -> Unit): Boolean {
    var onHome by remember { mutableStateOf(false) }
    val latestTabs by rememberUpdatedState(tabs)
    val latestOnLeave by rememberUpdatedState(onLeave)
    DisposableEffect(navController) {
        var page: String? = null
        var kept: SavedStateHandle? = null
        val listener = NavController.OnDestinationChangedListener { controller, destination, _ ->
            val entry = controller.currentBackStackEntry
            val shows = homeShows(destination.route, latestTabs) ?: entry.keptOverHome(otherwise = kept?.get(LINK_TO_HOME) ?: onHome)
            if (onHome && !shows) latestOnLeave(page)
            onHome = shows
            page = entry?.id
            kept = entry?.savedStateHandle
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
 * Whether the page at [route] is Home, true, or another of the bottom bar's [tabs], More or its
 * Settings, false. Null for any other, a feature the bar does not show included, which is where it
 * was opened, over Home or not: iOS keeps those on the stack of the tab they were opened from. One
 * a link opened is where [openLink] says.
 */
internal fun homeShows(route: String?, tabs: List<AppFeature>): Boolean? = when {
    route == Screen.Home.route -> true
    route == Screen.More.route || route == Screen.Settings.route || tabs.any { it.toRoute() == route } -> false
    else -> null
}

/**
 * Runs [open], which opens the page a link, a notification, a widget or the flip to Library asks
 * for: none is opened from the page on screen, so the snow over Home ends there, but for an
 * assignment ([target]), which iOS opens on Home (ContentView.swift, `route`).
 */
internal fun <T> NavController.openLink(target: String, open: () -> T): T {
    val left = currentBackStackEntry?.savedStateHandle
    left?.set(LINK_TO_HOME, Screen.Assignment.idIn(target) != null)
    return try {
        open()
    } finally {
        left?.remove<Boolean>(LINK_TO_HOME)
    }
}

private const val OVER_HOME = "homeSnowOverHome"

/** On the page a link leaves, while it opens: whether it opens on Home. */
private const val LINK_TO_HOME = "homeSnowLinkToHome"
