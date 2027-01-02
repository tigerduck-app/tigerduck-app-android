package org.ntust.app.tigerduck.sync

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.ClassTableSwitch
import org.ntust.app.tigerduck.display.DisplayChoices
import org.ntust.app.tigerduck.notification.BackgroundSyncWorker

/** [syncAtEachTurn] over the app's switch: the sync is the worker's, as at a push, which fetches the term and uploads its roster. */
internal fun startWithdrawnTurns(
    context: Context, scope: CoroutineScope, prefs: AppPreferences, choices: DisplayChoices, isSignedIn: () -> Boolean,
): Job = scope.launch {
    syncAtEachTurn(choices.switched.filter { it == ClassTableSwitch.WITHDRAWN }, { isSignedIn() && SyncPolicies(prefs).current.uploadsCourses }) {
        // Off the main thread: it reads the queued syncs.
        withContext(Dispatchers.IO) { BackgroundSyncWorker.requestSync(context) }
    }
}

/**
 * A [sync] at each turn of "Show withdrawn courses" ([turns]) while this phone [uploads] its courses:
 * the term's roster says which it withdrew from, and with the switch off none, and the class table
 * alone would fetch and send it only at the next launch or pull. The current term's alone: an older
 * one goes up as the class table fetches it, and another device reads what was withdrawn from there
 * off the transcript itself, as this one did. The switch as another device turned it is no turn: that
 * device's roster is up already, and this phone's next sync sends what it then says.
 */
internal suspend fun syncAtEachTurn(turns: Flow<ClassTableSwitch>, uploads: () -> Boolean, sync: suspend () -> Unit) {
    turns.conflate().collect { if (uploads()) sync() }
}
