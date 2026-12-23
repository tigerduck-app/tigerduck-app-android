package org.ntust.app.tigerduck.network

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers

/** A [NetworkChecker] that goes by the system's network state, and whose [probe] gets through nowhere unless told. */
internal fun networkChecker(
    context: Context,
    scope: CoroutineScope = CoroutineScope(Dispatchers.Unconfined),
    now: () -> Long = { 0L },
    probe: suspend () -> Boolean = { false },
) = NetworkChecker(context, scope, now, probe)
