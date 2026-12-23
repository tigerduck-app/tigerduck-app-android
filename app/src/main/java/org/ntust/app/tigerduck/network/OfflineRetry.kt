package org.ntust.app.tigerduck.network

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * One page's refresh made again after it found no network, once there is one or the app is back in
 * front (iOS's `OfflineRetry`, tigerduck-app#1249): before, only a pull or a relaunch did. [refresh]
 * is the page's quiet one, with no snackbar, since nobody asked; still offline, it is not called and
 * stays due. It reads the page's data again and resends nothing.
 *
 * Held by the page's view model and touched only from its main-thread scope.
 */
class OfflineRetry(
    private val isReachable: suspend () -> Boolean,
    returns: Flow<Unit>,
    scope: CoroutineScope,
    private val refresh: () -> Unit,
) {
    constructor(network: NetworkChecker, scope: CoroutineScope, refresh: () -> Unit) :
        this(network::isReachable, network.returns, scope, refresh)

    private var isDue = false

    /** The fetches out that began with no network. */
    private var begunOffline = 0

    init {
        scope.launch { returns.collect { retryIfDue() } }
    }

    /** Whether there is a network, for a refresh about to start; without one, the refresh is due. */
    suspend fun online(): Boolean = isReachable().also { isDue = !it }

    /**
     * Runs [fetch], which asks its servers whatever the network. One begun offline is due again
     * once it ends: a network back meanwhile came too late for the requests that had failed.
     */
    suspend fun watch(fetch: suspend () -> Unit) {
        if (online()) return fetch()
        begunOffline++
        try {
            fetch()
        } finally {
            begunOffline--
        }
        isDue = true
        retryIfDue()
    }

    private suspend fun retryIfDue() {
        if (!isDue || begunOffline > 0 || !isReachable()) return
        // Another caller may have refreshed, or begun to, while the probe was out.
        if (!isDue || begunOffline > 0) return
        isDue = false
        refresh()
    }
}
