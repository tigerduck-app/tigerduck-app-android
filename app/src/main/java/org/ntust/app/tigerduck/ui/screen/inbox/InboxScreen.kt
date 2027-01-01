package org.ntust.app.tigerduck.ui.screen.inbox

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.inbox.InboxItem
import org.ntust.app.tigerduck.ui.component.EmptyStateView
import org.ntust.app.tigerduck.ui.component.PageScaffold
import org.ntust.app.tigerduck.ui.component.ServerKind
import org.ntust.app.tigerduck.ui.component.SyncStatusDot
import org.ntust.app.tigerduck.ui.component.TigerPullToRefresh
import org.ntust.app.tigerduck.ui.component.UnreadFilterButton
import org.ntust.app.tigerduck.ui.component.arriving
import org.ntust.app.tigerduck.ui.component.rememberArrived
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodlePage
import org.ntust.app.tigerduck.ui.screen.coursemoodle.openMoodlePage

/** The notifications page, opened by Home's bell, as the iPhone's `InboxView`. [opening] is the item a tapped notification names. */
@Composable
internal fun InboxScreen(
    opening: String?,
    onBack: () -> Unit,
    onOpen: (InboxPlace) -> Unit,
    viewModel: InboxViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    val isFirstLoad by viewModel.isFirstLoad.collectAsStateWithLifecycle()
    val unreadOnly by viewModel.unreadOnly.collectAsStateWithLifecycle()

    val scope = rememberCoroutineScope()
    var openingJob by remember { mutableStateOf<Job?>(null) }
    // Once for each tap of a notification: not on the way back from what it opened, but again after
    // a rotation that came before it did.
    var opened by rememberSaveable(opening) { mutableStateOf(false) }
    val open: (InboxItem) -> Unit = { item ->
        openingJob?.cancel()
        openingJob = scope.launch {
            val place = viewModel.open(item)
            opened = true
            when (place) {
                null -> Unit
                is InboxPlace.AssignmentOnMoodle -> openMoodlePage(context, MoodlePage.assignment(place.cmid))
                else -> onOpen(place)
            }
        }
    }

    LifecycleResumeEffect(viewModel) {
        viewModel.shown(true)
        onPauseOrDispose { viewModel.shown(false) }
    }
    LaunchedEffect(opening) { if (opening != null && !opened) viewModel.item(opening)?.let(open) }

    PageScaffold(
        title = stringResource(R.string.inbox_title),
        onBack = onBack,
        syncDot = { SyncStatusDot(servers = listOf(ServerKind.MOODLE), isLoading = isRefreshing, syncedAtMs = state.syncedAtMs) },
        actions = {
            UnreadFilterButton(
                unreadOnly = unreadOnly,
                label = stringResource(R.string.inbox_show_unread_only_action),
                markAllReadLabel = stringResource(R.string.inbox_mark_all_read_action),
                onUnreadOnlyChange = viewModel::showUnreadOnly,
                onMarkAllRead = viewModel::markAllRead.takeIf { state.hasUnread },
            )
        },
    ) { padding ->
        TigerPullToRefresh(
            isRefreshing = isRefreshing,
            onRefresh = viewModel::pull,
            modifier = Modifier.fillMaxSize().padding(padding),
            refreshingMessage = stringResource(R.string.refreshing_message),
        ) {
            InboxList(state, unreadOnly, isFirstLoad, onOpen = open, onSetRead = viewModel::setRead)
        }
    }
}

@Composable
internal fun InboxList(
    state: InboxState,
    unreadOnly: Boolean,
    isFirstLoad: Boolean,
    onOpen: (InboxItem) -> Unit,
    onSetRead: (Boolean, InboxItem) -> Unit,
) {
    val shown = if (unreadOnly) state.items.filter { !it.isRead } else state.items
    val arrived = rememberArrived(shown.map { it.key }, list = unreadOnly)
    LazyColumn(
        state = rememberLazyListState(),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
    ) {
        if (shown.isEmpty()) {
            item(key = "empty") {
                Box(Modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) {
                    if (isFirstLoad && state.items.isEmpty()) {
                        CircularProgressIndicator()
                    } else {
                        EmptyStateView(
                            icon = Icons.Outlined.Notifications,
                            title = stringResource(if (unreadOnly) R.string.inbox_no_unread_title else R.string.inbox_empty_title),
                            message = null,
                        )
                    }
                }
            }
        }
        items(shown, key = { it.key }) { item ->
            InboxRow(
                item = item,
                courseName = state.courseName(item),
                onOpen = { onOpen(item) },
                onToggleRead = { onSetRead(!item.isRead, item) },
                modifier = arriving(item.key in arrived, anyNew = arrived.isNotEmpty()).padding(vertical = 4.dp),
            )
        }
    }
}
