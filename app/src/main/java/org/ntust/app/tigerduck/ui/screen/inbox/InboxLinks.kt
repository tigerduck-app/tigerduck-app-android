// What the app's other pages have of the notifications page: Home's bell, and the marks they leave on its items.

package org.ntust.app.tigerduck.ui.screen.inbox

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.auth.session.AccountSession
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.inbox.InboxContent
import org.ntust.app.tigerduck.inbox.InboxItem
import org.ntust.app.tigerduck.inbox.InboxRefresh
import org.ntust.app.tigerduck.inbox.InboxStore
import org.ntust.app.tigerduck.inbox.InboxSwitch
import org.ntust.app.tigerduck.inbox.assignmentId
import javax.inject.Inject

/** The notifications page's items, for the pages that show what they tell of. */
@OptIn(StartsAccountWork::class)
@HiltViewModel
class InboxLinksViewModel @Inject constructor(
    private val store: InboxStore,
    private val refresh: InboxRefresh,
    private val session: AccountSession,
    val tellsNews: InboxSwitch,
) : ViewModel() {
    val hasUnread: Flow<Boolean> = store.document.map { document -> document.items.any { !it.isRead } }.distinctUntilChanged()

    /** Home was pulled: the notifications and the grades are asked again as well. */
    fun homePulled() = refresh.start(session.current, pulled = true)

    /** The page that shows what those that [matches] tell of is open. */
    suspend fun keepRead(matches: (InboxItem) -> Boolean) = store.keepingRead(session.current, matches)

    /** The grades are on the screen, those just fetched included. */
    fun scoresSeen() = refresh.scoresSeen(session.current)
}

/** Home's bell, left out signed out. */
@Composable
internal fun HomeInboxButton(signedIn: Boolean, links: InboxLinksViewModel, onClick: () -> Unit) {
    if (!signedIn) return
    val hasUnread by links.hasUnread.collectAsStateWithLifecycle(initialValue = false)
    InboxButton(hasUnread, onClick)
}

/** Home's bell, with a red dot while anything is unread. */
@Composable
internal fun InboxButton(hasUnread: Boolean, onClick: () -> Unit) {
    val unread = stringResource(R.string.inbox_unread_label)
    IconButton(onClick = onClick, modifier = Modifier.semantics { if (hasUnread) stateDescription = unread }) {
        Box {
            Icon(Icons.Outlined.Notifications, contentDescription = stringResource(R.string.inbox_title))
            if (hasUnread) {
                Box(Modifier.align(Alignment.TopEnd).offset(1.dp, (-1).dp).size(8.dp).background(MaterialTheme.colorScheme.error, CircleShape))
            }
        }
    }
}

/** The page around this shows announcement [discussionId], opened from anywhere: its item is read. */
@Composable
internal fun MarksAnnouncementRead(discussionId: Int, links: InboxLinksViewModel = hiltViewModel()) {
    KeepsRead(discussionId, links) { it.content == InboxContent.Announcement(discussionId) }
}

/** The page around this shows assignment [id], its grade included. */
@Composable
internal fun MarksAssignmentRead(id: String?, links: InboxLinksViewModel = hiltViewModel()) {
    if (id != null) KeepsRead(id, links) { it.assignmentId?.toString() == id }
}

/** Only while the page is in front: what comes while the app is away was not seen, and is told. */
@Composable
private fun KeepsRead(key: Any, links: InboxLinksViewModel, matches: (InboxItem) -> Boolean) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(key, lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { links.keepRead(matches) } }
}

/** The page around this shows the grades, as it opens and as it is left. */
@Composable
internal fun MarksGradesRead(links: InboxLinksViewModel = hiltViewModel()) {
    DisposableEffect(links) {
        links.scoresSeen()
        onDispose { links.scoresSeen() }
    }
}
