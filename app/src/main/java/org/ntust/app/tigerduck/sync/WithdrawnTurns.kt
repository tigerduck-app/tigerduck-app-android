package org.ntust.app.tigerduck.sync

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop

/**
 * A [sync] at each turn of "Show withdrawn courses" ([shows]) while this phone [uploads] its courses:
 * the term's roster says which it withdrew from, and with the switch off none, and the class table
 * alone would fetch and send it only at the next launch or pull.
 */
internal suspend fun syncAtEachTurn(shows: StateFlow<Boolean>, uploads: () -> Boolean, sync: suspend () -> Unit) {
    // Its value as this starts is no turn.
    shows.drop(1).collect { if (uploads()) sync() }
}
