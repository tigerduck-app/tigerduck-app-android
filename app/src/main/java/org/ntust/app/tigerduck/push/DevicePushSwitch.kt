package org.ntust.app.tigerduck.push

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.shared.account.SignIn
import java.util.concurrent.atomic.AtomicInteger

/**
 * A kind of push the student turns off for this device, which only the backend can hold back (iOS
 * DevicePushSwitch.swift): on by default, kept on the device through a sign-out, and sent with every
 * registration that carries a token ([withPushSwitches]). F-Droid has no push and never shows one;
 * its client refuses the change ([preferencesPatchBlockedOnFdroid]).
 *
 * Kept under [key] in [PushRegistrationService]'s file beside the server-push opt-out, the other
 * device-wide push switch.
 */
abstract class DevicePushSwitch internal constructor(
    context: Context,
    private val key: String,
    /** Sends the switch as it is asked to be, and answers as the backend holds it now. */
    private val send: suspend (on: Boolean, signIn: SignIn) -> Boolean?,
) {
    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * The switch as every page shows it, which a change outlives: [on] as the backend last took it,
     * or as it starts, on; [busy] while a change is out or waits its turn; [failed] after one the
     * backend did not take, until a later one is taken or a page that showed it closes
     * ([failureSeen]), as iOS's `pushUpdateFailed`.
     */
    data class State(val on: Boolean, val busy: Boolean = false, val failed: Boolean = false)

    private val _state = MutableStateFlow(State(prefs.pushEnabled(key)))
    val state: StateFlow<State> = _state.asStateFlow()

    // Changes begun and not ended, for [State.busy].
    private val changing = AtomicInteger()

    /**
     * Turns the switch [on] for this device, under [signIn], the
     * backend's `PATCH /devices/{id}/preferences`, kept only once its answer names the new value.
     * Throws otherwise, the switch left as it was and the failure kept ([State.failed]). Seen
     * through once begun: a page closed meanwhile would leave the backend holding a value this
     * phone does not show. Under [devicePushWrites], so two taps reach the backend in the order
     * they were made, and no registration that read the switch before is still out.
     */
    suspend fun set(on: Boolean, signIn: SignIn): Unit = withContext(NonCancellable) {
        changing.incrementAndGet()
        _state.update { it.copy(busy = true) }
        try {
            devicePushWrites.withLock {
                val held = send(on, signIn)
                if (held != on) throw PushApiException("$key not taken: the answer holds $held")
                prefs.edit().keepPush(key, on).apply()
                _state.update { it.copy(on = on, failed = false) }
            }
        } catch (e: Exception) {
            _state.update { it.copy(failed = true) }
            throw e
        } finally {
            changing.decrementAndGet()
            _state.update { it.copy(busy = changing.get() > 0) }
        }
    }

    /** A page that showed the last failure has closed: the next one opens without it. */
    fun failureSeen() {
        _state.update { it.copy(failed = false) }
    }

    private companion object {
        const val PREFS_NAME = "push_diagnostics"
    }
}

/**
 * One write of a device's push switches on the wire at a time, for the whole process as the switches
 * are the device's: a change ([DevicePushSwitch.set]), or an account registration, which reads them
 * under it ([PushRegistrationService]). A registration that read one before a change would
 * otherwise reach the backend after the change, and undo it.
 */
internal val devicePushWrites = Mutex()

/** This registration with the device's push switches as kept in [PushRegistrationService]'s file, [kept]. */
internal fun DeviceRegisterRequest.withPushSwitches(kept: SharedPreferences): DeviceRegisterRequest =
    copy(bulletinPushEnabled = kept.pushEnabled(KEY_BULLETIN_PUSH), penPalPushEnabled = kept.pushEnabled(KEY_PEN_PAL_PUSH))

// Each switch's key, here in the source that opens the file, for the account inventory's check.
internal const val KEY_BULLETIN_PUSH = "bulletin_push_enabled"
internal const val KEY_PEN_PAL_PUSH = "pen_pal_push_enabled"

/** The push switch kept under [key]; on until turned off. */
internal fun SharedPreferences.pushEnabled(key: String): Boolean = getBoolean(key, true)

private fun SharedPreferences.Editor.keepPush(key: String, on: Boolean): SharedPreferences.Editor = putBoolean(key, on)
