package org.ntust.app.tigerduck.penpal

import org.ntust.app.tigerduck.demo.DemoPenPals
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.sync.SyncCategory
import org.ntust.app.tigerduck.sync.SyncPolicies
import org.ntust.app.tigerduck.sync.SyncPolicy
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Whether this device may read its pen pals or pair, for a sign-in (iOS PenPalRefresh.swift:68-79,
 * PenPalPairing.swift:66-69 and CloudSyncPreference.swift:37). TigerSync is read through
 * [SyncPolicies] alone, each answer one reading of it, and the demo through [DemoPenPals]: the
 * demo's pen pal lives on this device, so no request of the demo's ever goes.
 */
@Singleton
class PenPalGate internal constructor(
    private val policy: () -> SyncPolicy,
    /** Whether a sign-in is the demo account's ([DemoPenPals.covers]). */
    private val covers: (SignIn) -> Boolean,
) {
    @Inject constructor(policies: SyncPolicies, demo: DemoPenPals) : this({ policies.current }, demo::covers)

    /** Whether a read for [signIn] may go: it stands, TigerSync is on (never on F-Droid), and it is not the demo's. */
    fun mayRead(signIn: SignIn): Boolean = signIn.isCurrent && policy().tigerSyncOn && !covers(signIn)

    /**
     * Why [signIn] cannot pair now, known before any request, or null when it may try: the demo
     * account, a build without TigerSync, no one [signedIn], or TigerSync and course sync not both
     * on, which the backend refuses as `sync_off`.
     */
    fun blocked(signIn: SignIn, signedIn: Boolean): PenPalPairingFailure? {
        val policy = policy()
        return when {
            covers(signIn) -> PenPalPairingFailure.DEMO
            !policy.flavorSyncs -> PenPalPairingFailure.FDROID
            !signedIn -> PenPalPairingFailure.SIGNED_OUT
            !policy.syncs(SyncCategory.COURSES) -> PenPalPairingFailure.NEEDS_SYNC
            else -> null
        }
    }

    /**
     * Whether the device's own sync pauses its pen pals now, so no class table draws them:
     * TigerSync off, except for the demo, whose pen pal is drawn while it is always off.
     */
    fun pausesPenPalsNow(signIn: SignIn): Boolean = !policy().tigerSyncOn && !covers(signIn)
}
