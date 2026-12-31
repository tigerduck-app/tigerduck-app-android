package org.ntust.app.tigerduck.browser.sites

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

/**
 * The sessions that ended with the last run of the app, of the [sites] that would open blank with
 * what is left of one ([SchoolSite.signsInAnew]). [signOut] drops an address's own cookies, then
 * calls its second argument.
 */
class EndedSessions(private val sites: List<SchoolSite>, private val signOut: (opening: String, ready: () -> Unit) -> Unit) {
    private val forgetting = Mutex()

    /** Whether [forget] ran to its end in this process; touched under [forgetting] alone. */
    private var forgot = false

    /**
     * Before the first page of this run of the app: signs the browser out of those sites, once, so
     * that a link to one, or a page of one put back from saved state, signs in again too, as
     * opening one does. A browser made meanwhile waits for it.
     */
    suspend fun forget() = forgetting.withLock {
        if (forgot) return@withLock
        for (host in sites.filter { it.signsInAnew }.flatMap { it.hosts }) {
            suspendCoroutine { done -> signOut("https://$host/") { done.resume(Unit) } }
        }
        forgot = true
    }
}
