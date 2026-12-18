// A Moodle page's pull to refresh, drawn by the status dot in its bar as every other page's pull is
// drawn by its header's dot: a ring that fills as the list is pulled past its top, a refresh when it
// is let go full, and the spinner while that refresh runs. Ported from iOS MoodleScreenChrome
// (tigerduck-app 8dee7619).
//
// A Moodle page's bar is pinned above the list it pulls, where LocalPullProgress does not reach,
// so the pull's progress is carried up to the dot here.

package org.ntust.app.tigerduck.ui.screen.coursemoodle

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.component.LocalPullProgress
import org.ntust.app.tigerduck.ui.component.ServerKind
import org.ntust.app.tigerduck.ui.component.ServerStatus
import org.ntust.app.tigerduck.ui.component.SyncStatusDot
import org.ntust.app.tigerduck.ui.component.TigerPullToRefresh

/** What a Moodle page's bar and its pulled list share: how far the pull has come, and its refresh. */
@Stable
internal class MoodlePull(private val scope: CoroutineScope) {
    /** How far the current pull has come, 0..1, for the dot's ring. */
    val progress: MutableFloatState = mutableFloatStateOf(0f)

    /** From the release that started a refresh until that refresh ends. */
    var isRefreshing by mutableStateOf(false)
        private set

    /** Runs [action], unless the refresh an earlier pull started is still running. */
    fun refresh(action: suspend () -> Unit) {
        if (isRefreshing) return
        isRefreshing = true
        scope.launch {
            try {
                action()
            } finally {
                isRefreshing = false
            }
        }
    }
}

@Composable
internal fun rememberMoodlePull(): MoodlePull {
    val scope = rememberCoroutineScope()
    return remember(scope) { MoodlePull(scope) }
}

/** The bar's status dot of a page [pull] refreshes: the pull's ring, and the spinner while its refresh runs. */
@Composable
internal fun MoodlePullDot(pull: MoodlePull) {
    CompositionLocalProvider(LocalPullProgress provides pull.progress) {
        SyncStatusDot(server = ServerKind.MOODLE, status = ServerStatus.UNKNOWN, isLoading = pull.isRefreshing)
    }
}

/** [content], which a pull refreshes through [refresh], with [pull] telling the bar's dot. */
@Composable
internal fun MoodlePullToRefresh(
    pull: MoodlePull,
    refresh: suspend () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    TigerPullToRefresh(
        isRefreshing = pull.isRefreshing,
        onRefresh = { pull.refresh(refresh) },
        modifier = modifier,
        onDragProgress = { pull.progress.floatValue = it },
        refreshingMessage = stringResource(R.string.refreshing_message),
        content = content,
    )
}
