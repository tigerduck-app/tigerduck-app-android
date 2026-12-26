// What Home does as its page comes, goes, resumes and pauses, and its no-network snackbar.

package org.ntust.app.tigerduck.ui.screen.home

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.component.PageLeftEffect

/**
 * Home's page as it comes and goes: [viewModel] loads, and fetches as its RefreshPolicy asks, each
 * time the page enters composition, hears when it leaves for another page, and on the page's own
 * resume and pause syncs, offers or withdraws the Play rating's moment, and resets the ignored tab.
 */
@Composable
internal fun HomePageEffects(viewModel: HomeViewModel) {
    LaunchedEffect(Unit) {
        viewModel.load()
        // Each time the page enters composition: a return to it from
        // another page fetches if its RefreshPolicy asks for that.
        viewModel.onPageShown()
    }
    PageLeftEffect(viewModel::onPageLeft)

    // When the Home screen leaves the foreground (tab switch, background),
    // reset the filter away from 已忽略 if it ended up empty. This makes the
    // "stay pinned on IGNORED tab while the user might want to undo" behavior
    // only apply *during* the current visit.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.syncOnForeground()
                // The page's own resume, for the Play rating's moment; its
                // lifecycle answers, right before the launch, whether it
                // still is resumed.
                viewModel.onPageResumed { lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) }
            } else if (event == Lifecycle.Event.ON_PAUSE) {
                viewModel.onHomePaused()
                // The moment the page offered is withdrawn with its pause.
                viewModel.onPagePaused()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
}

/** Says in [snackbarHostState] that there is no network, each time [viewModel] finds none. */
@Composable
internal fun NoNetworkSnackbar(viewModel: HomeViewModel, snackbarHostState: SnackbarHostState) {
    val resources = LocalResources.current
    // Key on viewModel so a fresh collector is launched on each remount;
    // collecting on Unit means events emitted while the screen is in the back
    // stack stay attached to a stale collector and can be lost.
    LaunchedEffect(viewModel) {
        viewModel.noNetworkEvent.collect {
            snackbarHostState.showSnackbar(resources.getString(R.string.error_network_unavailable))
        }
    }
}
