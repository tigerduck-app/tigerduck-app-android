package org.ntust.app.tigerduck.ui.screen.announcements

import org.ntust.app.tigerduck.ui.screen.announcements.AnnouncementsViewModel.State

/**
 * How many more older pages the bulletin list asks for, one after another. The backend's list takes
 * a cursor and a page size and nothing to search or filter by, so a search finds an older bulletin
 * only once its page is loaded: while a narrowed list ([isNarrowed]) shows fewer than
 * [SCREENFUL] it walks on, for [SEARCH_PAGES] pages at most. A page once loaded serves every later
 * search, so the letters of one search do not ask for the same page again. Main thread only.
 */
internal class OlderBulletins {
    /** Pages still to load ahead of the scroll after a refresh, which the list does not show. */
    private var ahead = 0

    /** The next page was asked for by hand: by a scroll to the end, or a button at it. */
    private var asked = false
    private var searchLeft = SEARCH_PAGES
    private var goal = SCREENFUL
    private var failed = false

    /** Older pages loaded since the last refresh, which starts again at the first. */
    private var loaded = 0

    /** A refresh's first page is in; anything older than these pages is a scroll's or a search's to ask for. */
    fun onRefreshed() {
        ahead = PAGES_AHEAD
        asked = false
        failed = false
        // A search cut short reads these again before it gets to what it has not seen.
        if (searchLeft > 0) searchLeft += loaded
        loaded = 0
    }

    /** Retry after a page failed: that page, whatever is left to search, and the search goes on with that. */
    fun onRetried() {
        asked = true
        failed = false
    }

    /** The search or a filter changed. */
    fun onNarrowed() {
        searchLeft = SEARCH_PAGES
        goal = SCREENFUL
        failed = false
    }

    /** More is asked for at the end of the list, [shown] bulletins long: a page, and a narrowed list walks on for more. */
    fun onMoreAsked(shown: Int) {
        asked = true
        searchLeft = SEARCH_PAGES
        goal = shown + SCREENFUL
        failed = false
    }

    fun onPage() {
        loaded++
        if (ahead > 0) ahead--
        if (searchLeft > 0) searchLeft--
        asked = false
    }

    /** A page failed: nothing more until the student does something. */
    fun onFailed() {
        ahead = 0
        asked = false
        failed = true
    }

    /** Whether the student waits for a page of [state]'s list, so the list says it is loading. */
    fun awaited(state: State): Boolean =
        asked || (!failed && searchLeft > 0 && state.isNarrowed && state.displayed.size < goal)

    fun wanted(state: State): Boolean = ahead > 0 || awaited(state)

    companion object {
        /** More bulletins than most screens show at once. */
        const val SCREENFUL = 15

        /** The most pages a narrowed list asks for at once, until it is asked for more by hand. */
        const val SEARCH_PAGES = 20

        private const val PAGES_AHEAD = 5

        /** Before the first page of a search, so it is asked for once the typing rests. */
        const val TYPING_REST_MS = 400L

        /** Between two pages. */
        const val PAGE_REST_MS = 150L
    }
}

/** [s] with the lists its search, departments, categories and read marks leave. */
internal fun applyFilters(s: State): State {
    val text = s.searchText.trim()
    val filtered = s.items.asSequence()
        .filter { s.showDeleted || !it.isDeleted }
        .filter { s.selectedOrgs.isEmpty() || it.canonicalOrg in s.selectedOrgs }
        .filter {
            s.selectedTags.isEmpty() || it.contentTags.any { tag -> tag in s.selectedTags }
        }
        .filter { text.isEmpty() || it.matchesSearch(text) }
        .toList()
    return withDisplayed(s.copy(filtered = filtered))
}

internal fun withDisplayed(s: State): State {
    val displayed = if (s.unreadOnly) s.filtered.filter { it.id !in s.readIds } else s.filtered
    return s.copy(displayed = displayed)
}

/** A department, category or search narrows the list, or only the unread ones are shown. */
internal val State.isNarrowed: Boolean
    get() = hasActiveFilter || unreadOnly

/**
 * Older bulletins are there to ask for, and nothing on screen is waiting for them: a search that
 * rests, its pages searched, or a list too short to scroll, which asks for none by itself.
 */
internal val State.canGoOn: Boolean
    get() = hasMore && loadState == AnnouncementsViewModel.LoadState.Loaded && !isPaginating && !olderFailed

/**
 * What stands in for [state]'s list. That nothing matches is said only once the older pages a
 * narrowed list asks for were searched: until then it is loading, or one of them failed.
 */
internal fun bulletinPlaceholder(state: State): BulletinPlaceholder? {
    val placeholder = bulletinPlaceholder(state.items.isNotEmpty(), state.displayed.isNotEmpty(), state.loadState)
    return when {
        placeholder != BulletinPlaceholder.EMPTY || !state.isNarrowed -> placeholder
        state.loadState is AnnouncementsViewModel.LoadState.Loading -> null
        state.isPaginating -> BulletinPlaceholder.SEARCHING
        state.olderFailed -> BulletinPlaceholder.FAILED
        else -> placeholder
    }
}
