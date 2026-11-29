package org.ntust.app.tigerduck.ui.component

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos

/**
 * A lazy page's list, which goes to the row a [FlashRequests.request] sent the user to: a lazy list
 * composes only what is on screen, so a row below the fold could neither come into view nor flash.
 * Asked before the page opened, it steps down the list, a screen at a time, until that row is
 * composed, which then comes into view and flashes ([flashOnRequest]). A request the page has no
 * row for lapses there, and the list goes back to its top. Every lazy page search opens takes it
 * in place of [rememberLazyListState].
 */
@Composable
fun rememberFlashListState(): LazyListState {
    val state = rememberLazyListState()
    val openedAt = remember { FlashRequests.clock() }
    val request = FlashRequests.waiting()
    LaunchedEffect(request) {
        // A request made once the page was open is for a row already on it, the root's own.
        if (request == null || request.at > openedAt) return@LaunchedEffect
        state.seek(request)
    }
    return state
}

/** Steps down until [request]'s row has taken it, cancelled as it does ([FlashRequests.claim]). */
private suspend fun LazyListState.seek(request: FlashRequests.Request) {
    // The rows on screen answer first.
    frames()
    while (FlashRequests.waits(request)) {
        val last = layoutInfo.visibleItemsInfo.lastOrNull() ?: break
        if (last.index >= layoutInfo.totalItemsCount - 1) break
        scrollToItem(last.index + 1)
        frames()
    }
    if (FlashRequests.claim(request)) scrollToItem(0)
}

/** Two frames: one to compose what came on screen, one for its rows' effects to answer. */
private suspend fun frames() {
    repeat(2) { withFrameNanos { } }
}
