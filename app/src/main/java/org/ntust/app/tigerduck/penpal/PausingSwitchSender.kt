package org.ntust.app.tigerduck.penpal

import org.ntust.app.tigerduck.demo.DemoPenPals
import org.ntust.app.tigerduck.push.COURSE_SYNC_OFF
import org.ntust.app.tigerduck.push.PushApiClient
import org.ntust.app.tigerduck.push.PushIdentity
import org.ntust.app.tigerduck.push.PushRegistrationService
import org.ntust.app.tigerduck.push.holdsCourseSyncOff
import org.ntust.app.tigerduck.shared.account.SignIn
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The two switches of this device whose turning off pauses every pen pal of a student whose last
 * sharing device it is: TigerSync, and course sync under it (iOS PenPalPausingSwitch).
 */
enum class PenPalPausingSwitch { TIGER_SYNC, COURSES }

/**
 * Sends a switch off that a pen pal's question confirmed, and waits for the backend to take it
 * (iOS PushRegistrationService.confirmOff): the switch stays on on this phone until then, so a
 * failure leaves it on, and the student's pen pals are paused only once it is really off.
 */
@Singleton
class PausingSwitchSender internal constructor(
    /** TigerSync's turn-off, which records the switch off once the backend took it. */
    private val tigerSyncOff: suspend (SignIn) -> Unit,
    /** Course sync's turn-off, which throws unless the backend took it. */
    private val courseSyncOff: suspend (SignIn) -> Unit,
    /** Whether a sign-in is the demo account's ([DemoPenPals.covers]). */
    private val covers: (SignIn) -> Boolean,
) {
    @Inject constructor(
        registration: PushRegistrationService,
        api: PushApiClient,
        identity: PushIdentity,
        demo: DemoPenPals,
    ) : this(
        // The queue every TigerSync PATCH takes: the switch is recorded off right as the backend took
        // it, before the check for a registration that crossed it and sent it on.
        tigerSyncOff = { registration.updateCloudSyncEnabled(false, it) },
        courseSyncOff = { signIn ->
            val held = api.updateDevicePreferences(identity.uuid(), signIn, COURSE_SYNC_OFF)
            check(held.holdsCourseSyncOff) { "the backend kept course sync on" }
        },
        covers = demo::covers,
    )

    /**
     * Sends [which] off under [signIn] and returns once the backend took it; throws otherwise, the
     * switch still on. TigerSync is then off on this phone too. Course sync is its screen's to turn
     * off, with the colors that follow it, and to send whole again
     * (iOS SyncContentSettingsView.swift:53-56). F-Droid sends neither: its client refuses both
     * (`preferencesPatchBlockedOnFdroid`). The demo's switches are this phone's alone, so nothing
     * goes for it.
     */
    suspend fun confirmOff(which: PenPalPausingSwitch, signIn: SignIn) {
        if (covers(signIn)) return
        when (which) {
            PenPalPausingSwitch.TIGER_SYNC -> tigerSyncOff(signIn)
            PenPalPausingSwitch.COURSES -> courseSyncOff(signIn)
        }
    }
}
