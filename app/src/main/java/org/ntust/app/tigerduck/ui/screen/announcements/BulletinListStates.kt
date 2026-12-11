package org.ntust.app.tigerduck.ui.screen.announcements

import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.network.model.BulletinSummary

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

internal enum class BulletinPlaceholder { EMPTY, FAILED, SIGNED_OUT, UNAVAILABLE }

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
