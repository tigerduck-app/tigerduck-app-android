package org.ntust.app.tigerduck.push

import android.content.Context
import android.content.SharedPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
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
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Whether the backend sends this device bulletin pushes (`bulletin_push_enabled`), as iOS's
 * `Defaults[.bulletinPushEnabled]`: on by default, kept on the device through a sign-out, and sent
 * with every registration that carries a token ([PushRegistrationService] reads it with
 * [bulletinPushEnabled]). The bulletin notifications page turns it ([set]). F-Droid has no push and
 * never shows the switch; its client refuses the change ([preferencesPatchBlockedOnFdroid]).
 *
 * Kept in [PushRegistrationService]'s file beside the server-push opt-out, the other device-wide
 * push switch.
 */
@Singleton
class BulletinPushSwitch internal constructor(
    context: Context,
    private val deviceId: () -> String,
    private val api: PushApiClient,
) {
    @Inject
    constructor(@ApplicationContext context: Context, identity: PushIdentity, api: PushApiClient) :
        this(context, identity::uuid, api)

    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * The switch as every page shows it, which a change outlives: [on] as the backend last took it,
     * or as it starts, on; [busy] while a change is out or waits its turn; [failed] after one the
     * backend did not take, until a later one is taken or a page that showed it closes
     * ([failureSeen]), as iOS's `pushUpdateFailed`.
     */
    data class State(val on: Boolean, val busy: Boolean = false, val failed: Boolean = false)

    private val _state = MutableStateFlow(State(prefs.bulletinPushEnabled()))
    val state: StateFlow<State> = _state.asStateFlow()

    // Changes begun and not ended, for [State.busy].
    private val changing = AtomicInteger()

    /**
     * Turns the switch [on] for this device, under [signIn], as iOS's `sendBulletinPushEnabled`: the
     * backend's `PATCH /devices/{id}/preferences`, kept only once its answer names the new value.
     * Throws otherwise, the switch left as it was and the failure kept ([State.failed]). Seen
     * through once begun: a page closed meanwhile would leave the backend holding a value this
     * phone does not show. Under [bulletinPushWrites], so two taps reach the backend in the order
     * they were made, and no registration that read the switch before is still out.
     */
    suspend fun set(on: Boolean, signIn: SignIn): Unit = withContext(NonCancellable) {
        changing.incrementAndGet()
        _state.update { it.copy(busy = true) }
        try {
            bulletinPushWrites.withLock {
                val answer = api.updateDevicePreferences(deviceId(), signIn, bulletinPushEnabled = on)
                if (answer.bulletinPushEnabled != on) {
                    throw PushApiException("bulletin push not taken: the answer holds ${answer.bulletinPushEnabled}")
                }
                prefs.edit().putBoolean(KEY_BULLETIN_PUSH_ENABLED, on).apply()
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
 * One write of the bulletin push switch on the wire at a time, for the whole process as the switch
 * is the device's: a change ([BulletinPushSwitch.set]), or an account registration, which reads the
 * switch under it ([PushRegistrationService]). A registration that read it before a change would
 * otherwise reach the backend after the change, and undo it.
 */
internal val bulletinPushWrites = Mutex()

/** The bulletin push switch as [BulletinPushSwitch] kept it in [PushRegistrationService]'s file; on until turned off. */
internal fun SharedPreferences.bulletinPushEnabled(): Boolean = getBoolean(KEY_BULLETIN_PUSH_ENABLED, true)

private const val KEY_BULLETIN_PUSH_ENABLED = "bulletin_push_enabled"
