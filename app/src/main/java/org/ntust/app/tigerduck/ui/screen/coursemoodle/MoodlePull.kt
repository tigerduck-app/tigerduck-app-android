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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.moodle.MoodleFeed
import org.ntust.app.tigerduck.ui.component.LocalPullProgress
import org.ntust.app.tigerduck.ui.component.ServerKind
import org.ntust.app.tigerduck.ui.component.ServerStatus
import org.ntust.app.tigerduck.ui.component.SyncStatusDot
import org.ntust.app.tigerduck.ui.component.TigerPullToRefresh

/**
 * What a Moodle page's status dot tells of the page's own feed: its refresh, the page's own timed
 * one included, and how its last fetch went. Not Moodle's status as every page has met it, which
 * another page's error would turn red. A page with no feed, as a discussion's thread, tells none,
 * and its dot shows only while pulled or while the pull's refresh runs. Ported from iOS
 * `MoodleLoad` (tigerduck-app d50feeee).
 */
internal data class MoodleLoad(
    val isRefreshing: Boolean = false,
    val status: ServerStatus = ServerStatus.UNKNOWN,
)

/** What this feed's page's dot tells: failed until a fetch answers again, OK once one has. */
internal val MoodleFeed.State<*>.load: MoodleLoad
    get() = MoodleLoad(
        isRefreshing = isRefreshing,
        status = when {
            failure != null -> ServerStatus.FAILED
            fetchesEnded > 0 -> ServerStatus.OK
            else -> ServerStatus.UNKNOWN
        },
    )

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

/** Whether the page refreshes: its feed, or the refresh its pull started. */
private fun MoodlePull.refreshing(load: MoodleLoad) = load.isRefreshing || isRefreshing

/**
 * The bar's status dot of a page [pull] refreshes: the pull's ring, the spinner while the page
 * refreshes, and red once [load], the page's own feed, failed.
 */
@Composable
internal fun MoodlePullDot(pull: MoodlePull, load: MoodleLoad = MoodleLoad()) {
    CompositionLocalProvider(LocalPullProgress provides pull.progress) {
        SyncStatusDot(server = ServerKind.MOODLE, status = load.status, isLoading = pull.refreshing(load))
    }
}

/**
 * [content], which a pull refreshes through [refresh], with [pull] telling the bar's dot. While the
 * page refreshes, its feed on its own included, a pull says so and starts nothing.
 */
@Composable
internal fun MoodlePullToRefresh(
    pull: MoodlePull,
    refresh: suspend () -> Unit,
    modifier: Modifier = Modifier,
    load: MoodleLoad = MoodleLoad(),
    content: @Composable () -> Unit,
) {
    TigerPullToRefresh(
        isRefreshing = pull.refreshing(load),
        onRefresh = { pull.refresh(refresh) },
        modifier = modifier,
        onDragProgress = { pull.progress.floatValue = it },
        refreshingMessage = stringResource(R.string.refreshing_message),
        content = content,
    )
}

/** What [feed], the one the page shows, tells the page's dot; nothing while there is none. */
@Composable
internal fun moodleLoad(feed: MoodleFeed<*>?): MoodleLoad =
    feed?.state?.collectAsStateWithLifecycle()?.value?.load ?: MoodleLoad()
