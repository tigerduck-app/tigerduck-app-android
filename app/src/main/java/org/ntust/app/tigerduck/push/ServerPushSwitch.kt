package org.ntust.app.tigerduck.push

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/**
 * The server notifications switch as every page shows it, which a change outlives: a page opened
 * again while the request is out shows the choice asked for, under way, and hears how it went.
 */
class ServerPushSwitch internal constructor(
    /** The choice as kept, read each time: a full reset clears it under a running app. */
    private val kept: () -> Boolean,
) {
    /**
     * The choice [asked] for while its request is out, and how many changes have [ended]: one kept
     * without a request, as the demo's is, ends before a collector sees it begin, and the count
     * alone then tells it to read the kept choice again.
     */
    private data class Change(val asked: Boolean? = null, val ended: Int = 0)

    private val change = MutableStateFlow(Change())

    private val _failures = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Each change the backend did not take, as it fails; none is replayed to a page opened later. */
    val failures: SharedFlow<Unit> = _failures.asSharedFlow()

    /** The choice asked for while its request is out, and the kept one otherwise. */
    fun isOn(scope: CoroutineScope): StateFlow<Boolean> = shown(scope) { it ?: kept() }

    /** Whether a request is out. */
    fun isChanging(scope: CoroutineScope): StateFlow<Boolean> = shown(scope) { it != null }

    /**
     * Turns the switch [on] with [send], which keeps the choice once the backend took it and says
     * whether it did. To its end once asked, past a page that has gone: the backend can take the
     * request after the caller left.
     */
    internal suspend fun change(on: Boolean, send: suspend () -> Boolean): Boolean = withContext(NonCancellable) {
        change.update { it.copy(asked = on) }
        try {
            send().also { if (!it) _failures.tryEmit(Unit) }
        } finally {
            change.update { Change(ended = it.ended + 1) }
        }
    }

    private fun shown(scope: CoroutineScope, read: (asked: Boolean?) -> Boolean): StateFlow<Boolean> =
        change.map { read(it.asked) }.stateIn(scope, SharingStarted.Eagerly, read(change.value.asked))
}
