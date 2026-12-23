package org.ntust.app.tigerduck.network

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * One page's refresh made again after it found no network, once there is one or the app is back in
 * front (iOS's `OfflineRetry`, tigerduck-app#1249): before, only a pull or a relaunch did. [refresh]
 * is the page's quiet one, with no snackbar, since nobody asked; still offline, it is not called and
 * stays due. It reads the page's data again and resends nothing.
 *
 * Each of [returns] is counted, and a look that found no network is due from the count it began at:
 * a return during the look or during another retry is newer than that, so none is missed.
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

    private val returned = MutableStateFlow(0)

    /** A refresh is due once [returned] is past this; null for none. */
    private val dueAfter = MutableStateFlow<Int?>(null)

    /** Whether a pull is still to be made: asked for, with no fetch made for it yet. */
    private var pullOwed = false

    init {
        scope.launch { returns.collect { returned.value++ } }
        scope.launch {
            combine(dueAfter, returned) { _, _ -> }.collect { if (isDue() && online()) refresh() }
        }
    }

    /** Whether there is a network, for a refresh about to start; without one, the refresh is due at the next return. */
    suspend fun online(): Boolean {
        val began = returned.value
        val online = isReachable()
        dueAfter.value = if (online) null else began
        return online
    }

    /**
     * Runs [fetch], which asks its servers whatever the network. One begun offline is due as soon as
     * it ends: a network back meanwhile came too late for the requests that had failed.
     */
    suspend fun watch(fetch: suspend () -> Unit) {
        val begunOnline = online()
        dueAfter.value = null
        fetch()
        if (!begunOnline) dueAfter.value = AT_ONCE
    }

    /** A pull was asked for: whichever fetch comes next, a retry or a return's, is made as the pull it is ([takePull]). */
    fun pull() {
        pullOwed = true
    }

    /** Whether the fetch starting now is to be made as a pull, which it then no longer owes. */
    fun takePull(): Boolean = pullOwed.also { pullOwed = false }

    /** Runs [fetch], inside [asPull] when it makes up for a pull, which stays owed if it found no network after all. */
    suspend fun fetch(asPull: suspend (suspend () -> Unit) -> Unit, fetch: suspend () -> Unit) {
        if (!takePull()) return fetch()
        asPull(fetch)
        if (dueAfter.value != null) pullOwed = true
    }

    private fun isDue(): Boolean = dueAfter.value?.let { returned.value > it } == true

    private companion object {
        /** Below every count, so what is due after it is due now. */
        const val AT_ONCE = -1
    }
}
