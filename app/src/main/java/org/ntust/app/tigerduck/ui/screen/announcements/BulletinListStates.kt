package org.ntust.app.tigerduck.ui.screen.announcements

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.network.model.BulletinSummary
import org.ntust.app.tigerduck.ui.component.AppBarState
import java.time.Instant

/**
 * The empty list's title and message. With bulletins loaded but none shown, a filter, a search or
 * unread only is what hid them, and the message says nothing matches rather than that there is
 * nothing at all.
 */
internal fun bulletinEmptyText(hasItems: Boolean, unreadOnly: Boolean, hasActiveFilter: Boolean): Pair<Int, Int> = when {
    !hasItems -> R.string.bulletin_no_bulletins_title to R.string.bulletin_no_bulletins_message
    else -> (if (unreadOnly) R.string.bulletin_no_unread_title else R.string.bulletin_no_bulletins_title) to
        (if (unreadOnly || hasActiveFilter) R.string.bulletin_no_match_message else R.string.bulletin_no_bulletins_message)
}

internal enum class BulletinPlaceholder { EMPTY, SEARCHING, FAILED, SIGNED_OUT, UNAVAILABLE }

/**
 * What stands in for an empty list, or null for none: a feed closed to the page whatever is in
 * hand ([AnnouncementsViewModel.State.feedClosed]); the failure only while there are no
 * bulletins at all -- bulletins a filter or search hides are still there, and saying the load
 * failed would hide that it was the filter -- and the empty state once a load has answered or
 * bulletins are in hand.
 */
internal fun bulletinPlaceholder(hasItems: Boolean, hasDisplayed: Boolean, loadState: AnnouncementsViewModel.LoadState): BulletinPlaceholder? = when {
    loadState == AnnouncementsViewModel.LoadState.SignedOut -> BulletinPlaceholder.SIGNED_OUT
    loadState == AnnouncementsViewModel.LoadState.Unavailable -> BulletinPlaceholder.UNAVAILABLE
    hasDisplayed -> null
    !hasItems && loadState is AnnouncementsViewModel.LoadState.Failed -> BulletinPlaceholder.FAILED
    hasItems || loadState is AnnouncementsViewModel.LoadState.Loaded -> BulletinPlaceholder.EMPTY
    else -> null
}

/**
 * Whether a bulletin answers the search [text]: its title as shown, its original title -- the
 * shown one may have been cleaned up past the wording someone remembers -- or its summary.
 */
internal fun BulletinSummary.matchesSearch(text: String): Boolean =
    displayTitle.contains(text, ignoreCase = true) ||
        title.contains(text, ignoreCase = true) ||
        summary?.contains(text, ignoreCase = true) == true

/** How long the app may sit in the background before the bulletin search is cleared on return. */
internal const val BULLETIN_SEARCH_RESET_MS = 5 * 60_000L

/** Whether coming back after [awayMs] in the background clears the search. */
internal fun bulletinSearchResets(awayMs: Long): Boolean = awayMs > BULLETIN_SEARCH_RESET_MS

/**
 * The list's order, `(postedAt DESC, id DESC)`, one row per id: server pages and cached rows merge
 * without duplicates or pinned posts jumping. A later row wins its id, so a fetch replaces the
 * cached row (an importance or title_clean update after the LLM run, say).
 */
internal fun sortedUnique(items: List<BulletinSummary>): List<BulletinSummary> {
    val byId = LinkedHashMap<Int, BulletinSummary>(items.size)
    for (item in items) byId[item.id] = item
    return byId.values.sortedWith(
        compareByDescending<BulletinSummary> { it.postedAt?.let(::parseInstant) ?: Instant.EPOCH }
            .thenByDescending { it.id }
    )
}

private fun parseInstant(raw: String): Instant =
    try {
        Instant.parse(raw)
    } catch (_: Exception) {
        Instant.EPOCH
    }

/**
 * A changed filter's or search's list starts at its top. Only a change: the list coming back into
 * the composition, as after a bulletin or a recreated activity, keeps the place it restores.
 *
 * After the process was killed the page comes back before its bulletins, and its saved departments
 * and categories only once their lists load ([AnnouncementsViewModel]). Neither is a change: the
 * place waits for the list it was in, unless the student moves the list first.
 */
@Composable
internal fun ScrollToTopOnFilter(state: AnnouncementsViewModel.State, listState: LazyListState, appBar: AppBarState) {
    val typed = listOf(state.unreadOnly, state.searchText).toString()
    // Unknown until the lists load: an empty selection before then is nobody's choice.
    val chips = state.taxonomy?.let { listOf(state.selectedOrgs.sorted(), state.selectedTags.sorted()).toString() }
    var shownTyped by rememberSaveable { mutableStateOf(typed) }
    var shownChips by rememberSaveable { mutableStateOf(chips) }
    // Read before the empty list is laid out, which forgets it.
    var place by remember {
        val saved = listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
        mutableStateOf(saved.takeIf { state.displayed.isEmpty() && it != TOP })
    }
    LaunchedEffect(typed, chips) {
        val changed = typed != shownTyped || (chips != null && shownChips != null && chips != shownChips)
        shownTyped = typed
        if (chips != null) shownChips = chips
        if (!changed) return@LaunchedEffect
        place = null
        // The bar first, then the jump. `scrollToItem` does not dispatch a single nested-scroll
        // delta, so a bar left part way up by the scroll that preceded the filter tap would stay
        // there over a list now at its very top -- a band of bare `contentPadding` where the
        // chrome belongs, until some later gesture happened to bring it back.
        appBar.snapToRest()
        listState.scrollToItem(0)
    }
    val listIsBack = state.displayed.isNotEmpty() && (chips != null || shownChips == null || shownChips == NO_CHIPS)
    LaunchedEffect(listIsBack) {
        val (index, offset) = place?.takeIf { listIsBack } ?: return@LaunchedEffect
        place = null
        if (listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset == TOP) listState.scrollToItem(index, offset)
    }
}

private val TOP = 0 to 0

/** No department and no category selected. */
private val NO_CHIPS = listOf(emptyList<String>(), emptyList<String>()).toString()
