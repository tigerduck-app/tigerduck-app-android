package org.ntust.app.tigerduck.ui.screen.announcements

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import org.ntust.app.tigerduck.R

/**
 * What follows the last bulletin of [state]'s list: the older page on its way, the one that failed
 * with a Retry for it, or the way on for a search that rests, whose few matches may leave nothing
 * to scroll.
 */
internal fun LazyListScope.bulletinListEnd(state: AnnouncementsViewModel.State, onRetry: () -> Unit, onSearchOn: () -> Unit) {
    when {
        state.isPaginating -> item(key = "pagination-spinner") {
            Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        }

        state.olderFailed -> item(key = "older-failed") {
            EndAction(R.string.action_retry, onRetry, said = stringResource(R.string.bulletin_load_failed_title))
        }

        state.searchRests -> item(key = "search-rests") { EndAction(R.string.action_continue, onSearchOn) }
    }
}

@Composable
private fun EndAction(label: Int, onClick: () -> Unit, said: String? = null) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (said != null) Text(said, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = onClick) { Text(stringResource(label)) }
    }
}

/**
 * The last bulletin on screen, each time the list has been scrolled on toward its end. A row that
 * comes in below a list at rest is no scroll, so what one search found does not start the next; nor
 * is the way back to the top that a changed filter takes.
 */
internal fun LazyListState.scrolledOnTo(): Flow<Int> = flow {
    var index = firstVisibleItemIndex
    var offset = firstVisibleItemScrollOffset
    snapshotFlow { Triple(firstVisibleItemIndex, firstVisibleItemScrollOffset, layoutInfo.lastVisibleBulletinId()) }
        .collect { (newIndex, newOffset, last) ->
            val on = newIndex > index || (newIndex == index && newOffset > offset)
            index = newIndex
            offset = newOffset
            if (on && last != null) emit(last)
        }
}.distinctUntilChanged()

/**
 * The id of the last bulletin on screen, which is what asks for the next page.
 *
 * By the item's key, not by where the item sits in the list: a place in the list is not a place
 * among the bulletins. The list carries a top anchor above them, and a header added later would
 * move them again -- so reading `displayed[index]`, which this used to do, went one past the end
 * of the bulletins exactly as the last of them came into view, found nothing, and never asked for
 * the page that was due. The key *is* the id (`key = { it.id }`), so this is still the O(1) it was
 * meant to be and is right whatever else the list puts above the bulletins. Picking out the Int
 * keys is what passes over the anchor, the pagination spinner and the bottom spacer, which the
 * list keys by String.
 */
internal fun LazyListLayoutInfo.lastVisibleBulletinId(): Int? =
    visibleItemsInfo.lastOrNull { it.key is Int }?.key as? Int
