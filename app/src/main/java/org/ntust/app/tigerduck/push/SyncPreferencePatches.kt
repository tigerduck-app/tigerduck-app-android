package org.ntust.app.tigerduck.push

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.util.logSummary

/**
 * The 同步內容 switches' PATCHes, one at a time (iOS PatchChains.syncPreferences): each sends every
 * switch as stored when its turn comes, and a course-sync turn-off that a pen pal's question
 * confirmed goes alone and stores the switch off in its own turn. Sent at once, a PATCH of every
 * switch read before that turn-off could land after it and turn course sync on again at the
 * backend while this phone has it off.
 *
 * A PATCH whose answer is lost may have been taken all the same, so the switches are owed from
 * before each goes until one that sent them as they still are lands, and sent again at each
 * registration that lands while they are owed, in this process or a later one
 * (iOS syncPreferencesPushPending).
 */
internal class SyncPreferencePatches(
    /** Where whether the switches are owed is kept. */
    private val kept: SharedPreferences,
    /** Every switch as stored now. */
    private val stored: () -> UpdateDevicePreferencesRequest,
    private val patch: suspend (UpdateDevicePreferencesRequest, SignIn) -> DevicePreferencesResponse,
    /** Stores course sync off on this phone. */
    private val storeCourseSyncOff: () -> Unit,
) {
    private val mutex = Mutex()

    /** Whether the switches are owed to the backend, which a landed registration sends ([sendAll]). */
    val owed: Boolean get() = kept.getBoolean(KEY_OWED, false)

    private fun owe(owed: Boolean) = kept.edit().putBoolean(KEY_OWED, owed).apply()

    /** Sends every switch as stored once the PATCHes before it have ended, under [signIn]; a failure is logged. */
    suspend fun sendAll(signIn: SignIn) = mutex.withLock {
        val sent = stored()
        owe(true)
        try {
            val _ = patch(sent, signIn)
            if (stored() == sent) owe(false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "sync preferences PATCH failed: ${e.logSummary()}")
        }
    }

    /**
     * Sends course sync off alone under [signIn] once the PATCHes before it have ended, and returns
     * once the backend took it, the switch then stored off on this phone in the same turn, before a
     * PATCH waiting behind it reads the switches (iOS PushRegistrationService.confirmOff). Throws
     * otherwise, the switch still on.
     */
    suspend fun sendCourseSyncOff(signIn: SignIn) = mutex.withLock {
        // Owed either way, until the screen sends every switch after it: a lost answer may have been taken.
        owe(true)
        check(patch(COURSE_SYNC_OFF, signIn).holdsCourseSyncOff) { "the backend kept course sync on" }
        if (signIn.isCurrent) storeCourseSyncOff()
    }

    companion object {
        private const val TAG = "Push.SyncPreferences"
        private const val KEY_OWED = "sync_preferences_owed"

        /** For an update after which the switches mean something else: the next registration that lands sends them. */
        fun oweAfterUpdate(context: Context) {
            context.getSharedPreferences("push_diagnostics", Context.MODE_PRIVATE).edit { putBoolean(KEY_OWED, true) }
        }
    }
}
