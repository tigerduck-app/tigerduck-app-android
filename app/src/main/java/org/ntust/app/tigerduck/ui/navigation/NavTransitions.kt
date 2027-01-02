package org.ntust.app.tigerduck.ui.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import org.ntust.app.tigerduck.ui.screen.home.snow.HomeSnowBankFading
import org.ntust.app.tigerduck.ui.screen.home.snow.LocalHomeSnowBankFade

// One slide for every push and pop, the back swipe included: NavHost's own
// predictive-back default is a scale-down to 70%, which Android 16 plays on
// every gesture back now that the app targets API 36.
private val slideSpec = slideTween<IntOffset>()

private fun <T> slideTween(): TweenSpec<T> = tween(300, easing = FastOutSlowInEasing)

/** The page underneath moves a window's width divided by this. */
internal const val UNDER_DRIFT = 4

/** [coveredPercent] of a page another covers whole. */
internal const val FULLY_COVERED = 100f

/**
 * How far a page opened over this one has come in, in percent of the way: 0 with this page on top,
 * [FULLY_COVERED] once it is covered, and between them as the slides above move the two pages, back
 * gestures and their cancel included. In percent, not a fraction: a move turned around halfway
 * settles with a spring, which stops within a hundredth of its end, here a tenth of a pixel.
 */
@Composable
internal fun AnimatedVisibilityScope.coveredPercent(): State<Float> =
    transition.animateFloat(transitionSpec = { slideTween() }, label = "covered") { if (it == EnterExitState.Visible) 0f else FULLY_COVERED }

/**
 * Whether moving from [from] to [to] slides rather than swapping at once.
 * Tabs are siblings with no left-to-right order, so moving onto a tab — or,
 * going back, off one — swaps the page in a frame, as iOS's tab bar does;
 * every other push and pop slides. A bottom-bar tap ([tabTapped]) always
 * swaps: tapping the first tab from a pushed screen pops back to it, which
 * would otherwise read as a back.
 */
internal fun slidesBetween(
    from: String?,
    to: String?,
    isPop: Boolean,
    tabRoutes: Set<String>,
    tabTapped: Boolean = false,
): Boolean = !tabTapped && if (isPop) from !in tabRoutes else to !in tabRoutes

/**
 * The move the latest bottom-bar tap made, as the ids of the back stack
 * entries it went from and to. Navigation Compose reports a tap on the first
 * tab from a pushed screen as a pop — popUpTo removes the screens above the
 * tab and nothing is pushed — so this record is what tells that tap apart
 * from a back. No back can repeat a recorded move: the entry a tap leaves is
 * either popped by it or left beneath the entry it lands on. It went from every entry on
 * screen at the tap: an editor whose changes are discarded for it is popped just before, and
 * is still what its transition starts from.
 */
internal class TabTap {
    private var from: Set<String> = emptySet()
    private var to: String? = null

    fun record(fromIds: Set<String>, toId: String?) {
        from = fromIds
        to = toId
    }

    fun made(fromId: String, toId: String): Boolean = fromId in from && toId == to
}

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.slides(
    isPop: Boolean,
    tabRoutes: Set<String>,
    tabTap: TabTap,
) = slidesBetween(
    initialState.destination.route,
    targetState.destination.route,
    isPop,
    tabRoutes,
    tabTapped = tabTap.made(initialState.id, targetState.id),
)

// A tab swaps at once. The crossfade it had faded the page it left out faster than it faded the
// new one in, so for a moment both were part see-through over the background: a flash before
// the switch.

/** The opened screen comes in from the end edge. */
internal fun AnimatedContentTransitionScope<NavBackStackEntry>.pushEnter(tabRoutes: Set<String>, tabTap: TabTap): EnterTransition =
    if (slides(isPop = false, tabRoutes, tabTap)) slideIntoContainer(SlideDirection.Start, slideSpec) else EnterTransition.None

/** The screen underneath drifts a quarter width towards the start. */
internal fun AnimatedContentTransitionScope<NavBackStackEntry>.pushExit(tabRoutes: Set<String>, tabTap: TabTap): ExitTransition =
    if (slides(isPop = false, tabRoutes, tabTap)) slideOutOfContainer(SlideDirection.Start, slideSpec) { it / UNDER_DRIFT } else ExitTransition.None

/** The screen underneath drifts back from a quarter width out. */
internal fun AnimatedContentTransitionScope<NavBackStackEntry>.popEnter(tabRoutes: Set<String>, tabTap: TabTap): EnterTransition =
    if (slides(isPop = true, tabRoutes, tabTap)) slideIntoContainer(SlideDirection.End, slideSpec) { it / UNDER_DRIFT } else EnterTransition.None

/** The closed screen leaves by the end edge; a back swipe drags it there. */
internal fun AnimatedContentTransitionScope<NavBackStackEntry>.popExit(tabRoutes: Set<String>, tabTap: TabTap): ExitTransition =
    if (slides(isPop = true, tabRoutes, tabTap)) slideOutOfContainer(SlideDirection.End, slideSpec) else ExitTransition.None

/**
 * A [composable] destination painted with the theme background. Many screens
 * leave their background to the outer Scaffold; while two screens slide past
 * each other, one would show through the other. Home's snow bank fades out over
 * the page the app leaves Home for ([HomeSnowBankFading]).
 */
internal fun NavGraphBuilder.page(
    route: String,
    arguments: List<NamedNavArgument> = emptyList(),
    content: @Composable AnimatedVisibilityScope.(NavBackStackEntry) -> Unit,
) = composable(route, arguments) { entry ->
    val page = this
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val fade = LocalHomeSnowBankFade.current
        // One copy, on the app's own pages: none on a page of a navigation inside one, the course sheet's.
        CompositionLocalProvider(LocalHomeSnowBankFade provides null) { page.content(entry) }
        if (fade != null) HomeSnowBankFading(fade, page = entry.id, isHome = route == Screen.Home.route)
    }
}
