package org.ntust.app.tigerduck.network

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Runs [call], a blocking one, apart from its caller on [dispatcher], and hands its answer over
 * only while the caller is still there for it. Cancelled (at a deadline, say), the caller stops
 * waiting at once: a blocking call does not stop for a cancelled coroutine, and one stuck where
 * Call.cancel cannot reach (an address lookup) would hold the caller till it ended. Then
 * [onCancel] cancels what the call is doing, and its answer is never read, even one that came
 * in just as the caller was cancelled: no session taken from a run given up on.
 */
internal suspend fun <T> awaitApart(
    onCancel: () -> Unit,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
    call: () -> T,
): T {
    currentCoroutineContext().ensureActive()
    val running = CoroutineScope(dispatcher).async { call() }
    return try {
        running.await().also { currentCoroutineContext().ensureActive() }
    } catch (e: CancellationException) {
        onCancel()
        running.cancel()
        throw e
    }
}
