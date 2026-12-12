package org.ntust.app.tigerduck.sync

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import org.ntust.app.tigerduck.data.preferences.AppPreferences

/**
 * Each reading of the switches ([SyncPolicies.current]) while collected: one as the collection
 * starts, then one after every write to the preferences they live in, [AppPreferences]' file,
 * whichever key it wrote, so a reader keeps what it needs and drops repeats itself. Conflated: a
 * slow reader gets the latest. Android calls the listener on the main thread.
 */
fun SyncPolicies.changes(context: Context): Flow<SyncPolicy> = callbackFlow {
    val prefs = context.getSharedPreferences(AppPreferences.PREFS_FILE, Context.MODE_PRIVATE)
    // Held by this flow: the preferences keep their listeners weakly.
    val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(current) }
    prefs.registerOnSharedPreferenceChangeListener(listener)
    // Read after the listener is on, so a write in between is not missed.
    send(current)
    awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
}.conflate()
