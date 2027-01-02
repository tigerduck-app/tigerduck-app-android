package org.ntust.app.tigerduck.ui.screen.coursemoodle

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.Badge
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.moodle.MoodleCourseStore
import org.ntust.app.tigerduck.data.moodle.MoodlePersonName
import org.ntust.app.tigerduck.network.model.moodle.MoodleDiscussion
import org.ntust.app.tigerduck.network.model.moodle.MoodleMember
import org.ntust.app.tigerduck.ui.theme.ContentAlpha
import java.text.NumberFormat

/**
 * A course's announcements, from its news forum on Moodle: pinned ones first, then newest first,
 * a page of twenty at a time. Loading the list marks nothing read; only opening one does.
 */
@Composable
fun MoodleAnnouncementsScreen(
    onBack: () -> Unit,
    onOpenRoute: (String) -> Unit,
    viewModel: MoodleCourseViewModel = hiltViewModel(),
) {
    val store by viewModel.store.collectAsStateWithLifecycle()
    MoodleSignedOutEffect(viewModel, onBack)
    val title = stringResource(R.string.feature_announcements)
    val news = store?.newsForum?.collectAsStateWithLifecycle()?.value
    // The announcements once the news forum is known; until then a pull fetches the forums, as iOS's.
    val pages = remember(store, news?.id) { news?.let { store?.discussions(it) } }
    MoodleListScaffold(
        title = title,
        onBack = onBack,
        moodlePath = news?.let { MoodlePage.forum(it.cmid) },
        load = moodleLoad(pages?.feed ?: store?.forums),
        refresh = {
            val shown = pages
            if (shown != null) shown.refresh() else store?.refreshForums()
        },
    ) { padding ->
        val current = store
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            when {
                current == null -> MoodleFirstLoad(failure = null, onRetry = {})
                pages == null -> ForumsFirstLoad(current)
                else -> DiscussionList(
                    pages = pages,
                    onOpen = { onOpenRoute(MoodleRoutes.announcement(current.courseId, it.id)) },
                )
            }
        }
    }
}

/** Before the course's news forum is known: the forums' first fetch, its error and retry. */
@Composable
private fun ForumsFirstLoad(store: MoodleCourseStore) {
    val state by store.forums.state.collectAsStateWithLifecycle()
    MoodleAutoRefresh(store, store.forums.ttlMs, store::awaitCache, { store.forumsFetchedAtMs }) { store.refreshForums() }
    val scope = rememberCoroutineScope()
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            MoodleFirstLoad(
                failure = if (state.isRefreshing) null else state.failure,
                onRetry = { scope.launch { store.refreshForums() } },
            )
        }
    }
}

/**
 * A discussion in a list: unread dot and bold title, pin, paperclip and time, then two lines of
 * its message, and with [showsFooter], as a forum's discussions show, the author ([member] once known) and the number
 * of replies. A long press offers "Open in Moodle".
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MoodleDiscussionCard(
    discussion: MoodleDiscussion,
    dateSeconds: Long,
    onClick: () -> Unit,
    showsFooter: Boolean = false, member: MoodleMember? = null,
) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    val unread = discussion.unreadCount > 0
    val unreadLabel = stringResource(R.string.bulletin_unread_dot_label)
    val pinnedLabel = stringResource(R.string.course_forum_pinned)
    val attachmentsLabel = stringResource(R.string.school_mail_attachments)
    val openInMoodle = stringResource(R.string.action_open_in_moodle)
    val replyLabel = stringResource(R.string.school_mail_reply)
    val spokenDate = MoodleDates.spoken(dateSeconds)
    val author = discussion.authorName?.let(MoodlePersonName::displayName)?.takeIf { it.isNotEmpty() }
    val replies = remember(discussion.replyCount) { NumberFormat.getIntegerInstance().format(discussion.replyCount) }
    val footer = showsFooter && (author != null || discussion.replyCount > 0)
    val spoken = remember(discussion, spokenDate, showsFooter) {
        listOfNotNull(
            unreadLabel.takeIf { unread },
            pinnedLabel.takeIf { discussion.isPinned },
            discussion.title,
            spokenDate,
            discussion.preview.takeIf { it.isNotEmpty() },
            attachmentsLabel.takeIf { discussion.attachments.isNotEmpty() },
            author.takeIf { showsFooter },
            "$replyLabel $replies".takeIf { showsFooter && discussion.replyCount > 0 },
        ).joinToString(", ")
    }
    Box {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    role = Role.Button,
                    onLongClickLabel = openInMoodle,
                    onLongClick = { menu = true },
                    onClick = onClick,
                )
                .clearAndSetSemantics { contentDescription = spoken },
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.Top) {
                    if (unread) {
                        Badge(
                            containerColor = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 7.dp, end = 6.dp),
                        )
                    }
                    if (discussion.isPinned) {
                        Icon(
                            Icons.Filled.PushPin,
                            contentDescription = null,
                            tint = MoodleOrange,
                            modifier = Modifier
                                .padding(top = 2.dp, end = 4.dp)
                                .size(16.dp),
                        )
                    }
                    Text(
                        text = discussion.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Normal,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    if (discussion.attachments.isNotEmpty()) {
                        Icon(
                            Icons.Filled.AttachFile,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY),
                            modifier = Modifier
                                .padding(top = 2.dp, end = 2.dp)
                                .size(16.dp),
                        )
                    }
                    Text(
                        text = MoodleDates.listDate(dateSeconds),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY),
                        maxLines = 1,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                if (discussion.preview.isNotEmpty()) {
                    Text(
                        text = discussion.preview,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (footer) DiscussionFooter(author, discussion.authorName.orEmpty(), member, discussion.replyCount, replies)
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text(openInMoodle) },
                leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null) },
                onClick = {
                    menu = false
                    openMoodlePage(context, MoodlePage.discussion(discussion.id))
                },
            )
        }
    }
}

/** A forum discussion's footer: its author's avatar and name, and a bubble with its reply count. */
@Composable
private fun DiscussionFooter(author: String?, fullName: String, member: MoodleMember?, replyCount: Int, replies: String) {
    val secondary = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.padding(top = 2.dp),
    ) {
        if (author != null) {
            MoodleAvatar(fullName, 18.dp, member = member)
            Text(
                author,
                style = MaterialTheme.typography.labelMedium,
                color = secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        } else {
            Spacer(Modifier.weight(1f))
        }
        if (replyCount > 0) {
            Icon(
                Icons.AutoMirrored.Outlined.Chat,
                contentDescription = null,
                tint = secondary,
                modifier = Modifier.size(14.dp),
            )
            Text(replies, style = MaterialTheme.typography.labelMedium, color = secondary, maxLines = 1)
        }
    }
}
