package org.ntust.app.tigerduck.ui.screen.mail

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.ntust.app.tigerduck.mail.SchoolMailRepository

/**
 * Warms the folders the user is *not* looking at, so switching chips paints from cache instead
 * of waiting on a round trip.
 *
 * Sequential, and on the connection the page already holds: Mail2000 caps connections and
 * answers "server busy" under load, so a fan-out here would be paid for by the screen the user
 * is actually reading. Twenty rows rather than a full page for the same reason -- it is enough
 * to fill a screen, and the real load that follows a chip tap replaces it.
 *
 * Silent by construction. It never touches loadState and never sets actionError: this is work
 * the user did not ask for, and a failure means only that a later chip tap is as slow as it
 * used to be.
 *
 * Fetched with `background = true`, so a warm can seed an empty folder cache but never
 * shorten one the user has already paged further than [SchoolMailListViewModel.PREFETCH_LIMIT].
 */
internal suspend fun SchoolMailRepository.warmFolders(queue: List<String>) {
    for (folder in queue) {
        currentCoroutineContext().ensureActive()
        try {
            loadPage(folder, null, SchoolMailListViewModel.PREFETCH_LIMIT, background = true)
        } catch (e: CancellationException) {
            // A cancelled prefetch must actually stop, not just skip to the next
            // iteration's isActive check -- runCatching would otherwise swallow this
            // too and let the loop carry on regardless of who cancelled it or why.
            throw e
        } catch (e: Throwable) {
            // Silent by design (see the doc above): a background warm's failure means
            // only that a later chip tap is as slow as it used to be.
        }
    }
}
