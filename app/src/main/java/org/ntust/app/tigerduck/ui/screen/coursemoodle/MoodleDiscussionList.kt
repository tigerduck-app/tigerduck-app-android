package org.ntust.app.tigerduck.ui.screen.coursemoodle

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.moodle.MoodleDiscussionPages
import org.ntust.app.tigerduck.data.moodle.MoodleDiscussionSearch
import org.ntust.app.tigerduck.data.moodle.MoodleDiscussions
import org.ntust.app.tigerduck.network.model.moodle.MoodleDiscussion
import org.ntust.app.tigerduck.network.model.moodle.MoodleMember
import org.ntust.app.tigerduck.ui.component.countedRefresh
import org.ntust.app.tigerduck.ui.component.searchPull
import org.ntust.app.tigerduck.ui.theme.ContentAlpha

/**
 * A forum's discussions, a page of twenty at a time. A pull at the top reveals a search
 * ([ListSearch]) of the ones loaded, by title, text or author, as iOS's `MoodleDiscussionsView`.
 */
@Composable
internal fun DiscussionList(
    pages: MoodleDiscussionPages,
    onOpen: (MoodleDiscussion) -> Unit,
    showsFooter: Boolean = false,
    members: List<MoodleMember> = emptyList(),
) {
    val list by pages.list.collectAsStateWithLifecycle()
    val feed by pages.feed.state.collectAsStateWithLifecycle()
    val loadingMore by pages.isLoadingMore.collectAsStateWithLifecycle()
    val pageFailure by pages.pageFailure.collectAsStateWithLifecycle()
    MoodleAutoRefresh(pages, pages.feed.ttlMs, { pages.feed.awaitCache() }, { pages.fetchedAtMs }) { pages.refresh() }

    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val search = rememberListSearch(::ListSearch)
    val all = remember(list) { list?.let { MoodleDiscussions.sorted(it, pages.byModified) }.orEmpty() }
    val discussions = remember(all, search.query) { MoodleDiscussionSearch.matching(search.query, all) }
    ScrollToTopOnSearch(search, listState)

    if (!search.hasQuery) NextPageAtEnd(pages, listState, discussions.lastOrNull()?.id)

    // The pull on both: a drag that starts on the drawer scrolls the list as one on the list does.
    Column(Modifier.fillMaxSize().searchPull(search.pull)) {
        if (list != null) ListSearchDrawer(search, listState)
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .testTag(DISCUSSION_LIST_TAG),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (list == null) {
                item {
                    MoodleFirstLoad(
                        failure = if (feed.isRefreshing) null else feed.failure,
                        onRetry = { scope.launch { pages.refresh() } },
                    )
                }
            } else {
                feed.failureBesideCopy?.let { failure ->
                    item(key = "failure") { MoodleRefreshFailure(failure, onRetry = { scope.launch { pages.refresh() } }) }
                }
                if (discussions.isEmpty() && search.hasQuery) item(key = "no-matches") { SearchNoMatches() }
                items(discussions, key = { it.id }) { discussion ->
                    MoodleDiscussionCard(
                        discussion = discussion,
                        dateSeconds = if (pages.byModified) discussion.modified else discussion.created,
                        onClick = { onOpen(discussion) },
                        showsFooter = showsFooter,
                        member = remember(members, discussion.authorId) { members.firstOrNull { it.id == discussion.authorId } },
                    )
                }
                // Only what has loaded is searched, so the end of the matches is not the list's.
                if (search.hasQuery) return@LazyColumn
                if (loadingMore) {
                    item(key = "loading") {
                        Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                        }
                    }
                } else if (pageFailure != null && list?.hasMore == true) {
                    item(key = "retry") {
                        PageRetry(pageFailure!!) { scope.launch { pages.loadMore(discussions.lastOrNull()?.id) } }
                    }
                }
            }
        }
    }
}

/**
 * Loads the next page once the list's end, [lastId], comes on screen. Left out while searching, when
 * the end is the last match: a search takes back a page still waited for too, as on iOS.
 */
@Composable
private fun NextPageAtEnd(pages: MoodleDiscussionPages, listState: LazyListState, lastId: Int?) {
    // Read through the latest list: the effect outlives the page it started with.
    val latestLastId by rememberUpdatedState(lastId)
    LaunchedEffect(listState, pages) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.key to latestLastId }
            .distinctUntilChanged()
            .filter { (visible, last) -> visible != null && visible == last }
            .collect { (visible, _) -> pages.loadMore(visible as Int) }
    }
}

internal const val DISCUSSION_LIST_TAG = "moodle_discussions"

/** The list's end when its next page failed, so a partial list does not pass for the whole. */
@Composable
private fun PageRetry(failure: Throwable, onRetry: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = moodleErrorMessage(failure),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY),
            textAlign = TextAlign.Center,
        )
        OutlinedButton(onClick = countedRefresh(onRetry)) { Text(stringResource(R.string.action_retry)) }
    }
}
