package org.ntust.app.tigerduck.update

import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.notification.BackgroundSyncWorker
import org.ntust.app.tigerduck.push.DepartingUnregisterWorker
import org.ntust.app.tigerduck.shared.RequestStop

/**
 * The app in front and usable: [app]'s own lifecycle, held short of started while [stopped], as an
 * update is required. What asks the servers at each return to the app follows this one, so it asks
 * nothing meanwhile and asks as at a return once the app is free again. Built and kept on the main
 * thread, which [scope] runs on too; the registry holds its owner weakly.
 */
class AppInUse(
    private val app: Lifecycle,
    private val stopped: StateFlow<Boolean>,
    scope: CoroutineScope,
) : LifecycleOwner {
    private val registry = LifecycleRegistry(this)

    override val lifecycle: Lifecycle get() = registry

    init {
        app.addObserver(LifecycleEventObserver { _, _ -> follow() })
        scope.launch { stopped.collect { follow() } }
    }

    /** Runs [work] in [scope], on the main thread, as the app starts and at every return to it, as the iPhone's scene activation does. */
    fun atEachReturn(scope: CoroutineScope, work: suspend () -> Unit) {
        scope.launch(Dispatchers.Main) { repeatOnLifecycle(Lifecycle.State.STARTED) { work() } }
    }

    private fun follow() {
        registry.currentState = minOf(app.currentState, if (stopped.value) Lifecycle.State.CREATED else Lifecycle.State.RESUMED)
    }
}

/**
 * Sends what waited, once a minimum lowered again frees the running app: the edits queued meanwhile,
 * with a full sync, and the unregister a sign-out owes, whose own retries may be hours apart by
 * then. An updated app starts free, and sends them as any start does.
 */
internal fun CoroutineScope.sendWhatWaitedForAnUpdate(context: Context) = launch(Dispatchers.IO) {
    RequestStop.stopped.drop(1).filter { !it }.collect {
        BackgroundSyncWorker.requestSync(context)
        DepartingUnregisterWorker.enqueue(context)
    }
}
