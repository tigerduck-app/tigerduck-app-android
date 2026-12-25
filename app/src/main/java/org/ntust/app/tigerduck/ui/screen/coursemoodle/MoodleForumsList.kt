package org.ntust.app.tigerduck.ui.screen.coursemoodle

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.moodle.MoodleCourseStore
import org.ntust.app.tigerduck.data.moodle.MoodleSections
import org.ntust.app.tigerduck.network.model.moodle.MoodleForum
import org.ntust.app.tigerduck.ui.component.EmptyStateView

/** The course's general forums, or that it has none, once Moodle or the phone's copy has said. */
@Composable
internal fun ForumsList(store: MoodleCourseStore, onOpen: (MoodleForum) -> Unit) {
    val state by store.forums.state.collectAsStateWithLifecycle()
    // Read off the same state as [covered], so the page never says "No forums" of a list on its way.
    val forums = remember(state.value) { MoodleSections.generalForums(state.value, store.courseId) }
    MoodleAutoRefresh(store, store.forums.ttlMs, store::awaitCache, { store.forumsFetchedAtMs }) { store.refreshForums() }
    val scope = rememberCoroutineScope()
    val covered = state.value?.courseIds?.contains(store.courseId) == true
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (!covered) {
            item {
                MoodleFirstLoad(
                    failure = if (state.isRefreshing) null else state.failure,
                    onRetry = { scope.launch { store.refreshForums() } },
                )
            }
        } else {
            state.failureBesideCopy?.let { failure ->
                item(key = "failure") { MoodleRefreshFailure(failure, onRetry = { scope.launch { store.refreshForums() } }) }
            }
            if (forums.isEmpty()) {
                item(key = "empty") {
                    EmptyStateView(Icons.AutoMirrored.Outlined.Chat, stringResource(R.string.course_moodle_forums_empty), message = null)
                }
            } else {
                item(key = "forums") {
                    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
                        Column {
                            forums.forEachIndexed { index, forum ->
                                if (index > 0) {
                                    HorizontalDivider(Modifier.padding(start = 56.dp), color = cardDividerColor())
                                }
                                MoodleCountRow(
                                    icon = Icons.AutoMirrored.Outlined.Chat,
                                    title = forum.name,
                                    count = forum.discussionCount,
                                    hasUnread = forum.unreadPostCount > 0,
                                    onClick = { onOpen(forum) },
                                    subtitle = forum.intro,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
