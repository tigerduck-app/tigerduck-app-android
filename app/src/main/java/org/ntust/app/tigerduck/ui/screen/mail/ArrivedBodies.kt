package org.ntust.app.tigerduck.ui.screen.mail

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.isActive
import org.ntust.app.tigerduck.mail.SchoolMailRepository
import kotlin.coroutines.coroutineContext

/**
 * Spec §5's body prefetch, on the foreground poll's path ([SchoolMailListViewModel]'s `poll`), of
 * the list's state [s] as that poll's fetch left it.
 *
 * [org.ntust.app.tigerduck.mail.sync.MailChecker] pulls a new mail's body down on the connection its check already holds, so
 * tapping the notification opens a mail that is already there rather than a spinner. The poll
 * never goes through `MailChecker.check`: it calls `fetchFirstPage` itself. So in the one case
 * where the mail is certain to be tapped within seconds -- the app open on this very list --
 * the row appeared within the minute and opening it still spun.
 *
 * Same constraints as the checker's version. Bounded to [SchoolMailListViewModel.BODY_PREFETCH_LIMIT] and newest
 * first, because a burst of mail must not turn one poll into a long one. Sequential, on the
 * connection the page already holds: Mail2000 caps connections and answers "server busy"
 * under load. Silent -- it touches neither [SchoolMailListViewModel.UiState.loadState] nor `actionError`, so
 * nothing here can change what the poll reports; a body that will not come down means only
 * that opening that mail is as slow as it used to be.
 *
 * No second connection and no change to the read path a tap takes:
 * [SchoolMailRepository.body] is already cache-first and already writes what it fetches back
 * to the cache, which is exactly the pair of calls the checker makes by hand.
 *
 * [previousNewest] is the highest inbox UID the list held *before* this poll's fetch, so the
 * arrivals are precisely the rows that fetch brought in -- never the page the user has been
 * looking at all along.
 */
internal suspend fun prefetchArrivedBodies(repository: SchoolMailRepository, s: SchoolMailListViewModel.UiState, previousNewest: Long) {
    if (s.loadState !is SchoolMailListViewModel.LoadState.Loaded) return
    val inbox = s.inboxFolder ?: return
    val arrivals = s.messages
        .filter { it.folder == inbox && it.uid > previousNewest }
        .sortedByDescending { it.uid }
        .take(SchoolMailListViewModel.BODY_PREFETCH_LIMIT)
    for (row in arrivals) {
        if (!coroutineContext.isActive) return
        try {
            repository.body(inbox, row.uid)
        } catch (e: CancellationException) {
            // A cancelled prefetch must actually stop, for the same reason as the warm (`startPrefetch`):
            // the page has gone away, or the user has asked for something else.
            throw e
        } catch (e: Throwable) {
            // Silent by design (see the doc above).
        }
    }
}
