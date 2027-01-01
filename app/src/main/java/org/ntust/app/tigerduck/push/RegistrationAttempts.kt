package org.ntust.app.tigerduck.push

// The bookkeeping of PushRegistrationService's registration attempts, which the automatic retry
// reads (isRegistrationRetryDue): pure functions, testable on their own.

/**
 * The two pieces of bookkeeping [isRegistrationRetryDue] reads, as
 * [PushRegistrationService] holds them: whether a registration asked for in
 * this process still has not landed, and how many attempts have failed in a
 * row.
 */
internal data class RegistrationAttemptState(
    val registrationOwed: Boolean,
    val consecutiveFailures: Int,
)

/**
 * [RegistrationAttemptState] after one pass through the registration path.
 *
 * - [landed]: a registration reached the server. The debt is paid and the
 *   streak resets — this is what makes the retry a no-op afterwards.
 * - a failure that [countsAsFailure] (no FCM token, or a rejected POST): the
 *   debt stands and the streak grows, so [registrationRetryBackoffMillis]
 *   spaces the next attempt further out.
 * - a failure that does not (the consent gate): nothing changes but the
 *   caller's clock. No retry can open that gate — only the user finishing
 *   onboarding, which registers immediately — so climbing the ladder there
 *   would leave the first attempt after consent half an hour away.
 *
 * Extracted as a pure function, like [applyOptOutIfAccepted] and
 * [isRegistrationRetryDue] itself, so this state→flag mapping is testable
 * on its own.
 */
internal fun RegistrationAttemptState.afterRegistrationAttempt(
    landed: Boolean,
    countsAsFailure: Boolean = true,
): RegistrationAttemptState = when {
    landed -> copy(registrationOwed = false, consecutiveFailures = 0)
    countsAsFailure -> copy(consecutiveFailures = consecutiveFailures + 1)
    else -> this
}

/**
 * Whether a failed registration climbs the retry's backoff: not when the
 * backoff was started over while it ran (a sign-in, or TigerSync turned on
 * after a failure), as iOS's `registerAgain` does not count it either; the
 * registration that follows at once starts the streak.
 */
internal fun failureCounts(streakResetWhileRunning: Boolean): Boolean = !streakResetWhileRunning

/**
 * What a registration request does: the bookkeeping it leaves behind, and
 * whether it may start a POST right now.
 */
internal data class RegistrationRequest(
    val state: RegistrationAttemptState,
    val startNow: Boolean,
)

/**
 * What [PushRegistrationService.scheduleRegister] does with a registration
 * request — a sign-in, an FCM token arriving, or consent landing — given
 * whether an unregister's DELETE is still in flight.
 *
 * [RegistrationRequest.startNow] is false for the duration of that DELETE:
 * a POST then would re-announce the `user_devices` row the DELETE is
 * removing under `anon-$deviceId`. The debt is recorded either way, which is
 * the whole point — a user who signs out and straight back in inside that
 * window has asked for a registration that cannot be served yet, and unless
 * the request is remembered the window swallows it, leaving neither a
 * registration nor anything for [isRegistrationRetryDue] to pick up.
 */
internal fun RegistrationAttemptState.onRegistrationRequested(isUnregistering: Boolean): RegistrationRequest =
    RegistrationRequest(state = copy(registrationOwed = true), startNow = !isUnregistering)

/**
 * How long the automatic registration retry waits after the last attempt:
 * 30 s after the first failure, 5 min after the second, then every 30 min
 * for as long as it keeps failing. [consecutiveFailures] of 0 is the wait
 * after the process starts, counted from then, which gives the startup
 * registration time to land before anything retries it.
 */
internal fun registrationRetryBackoffMillis(consecutiveFailures: Int): Long = when {
    consecutiveFailures <= 1 -> 30_000L
    consecutiveFailures == 2 -> 5 * 60_000L
    else -> 30 * 60_000L
}

/**
 * One pass through the registration path: whether it [landed], and whether it
 * went [withAccount], registering the signed-in account, with the TigerSync
 * switch as [syncOn], as well as announcing the device.
 */
internal data class RegistrationPass(
    val landed: Boolean,
    val withAccount: Boolean = false,
    val syncOn: Boolean = false,
)

/**
 * Whether this pass already did what a registration asked for while it ran
 * would do, so that none follows it: it landed, [sentToken] is still the
 * token held, and it registered the account with the TigerSync switch as it
 * is now if one is signed in now. A pass made signed out lands with the
 * device announced alone.
 */
internal fun RegistrationPass.covers(
    sentToken: String?,
    tokenNow: String?,
    signedInNow: Boolean,
    cloudSyncNow: Boolean,
): Boolean = landed && sentToken == tokenNow &&
    (if (withAccount) syncOn == cloudSyncNow else !signedInNow)

/**
 * Whether this pass, ended, left the server holding a TigerSync switch other
 * than the one this phone has now ([cloudSyncNow]): it registered the account
 * with the switch as it read it when it was sent, and the switch was flipped
 * while it was out. Its request may have reached the server after the
 * switch's own PATCH and undone it, so the registration goes again with the
 * switch as it is now (tigerduck-app-android#200).
 */
internal fun RegistrationPass.leftSwitchBehind(cloudSyncNow: Boolean): Boolean =
    landed && withAccount && syncOn != cloudSyncNow
