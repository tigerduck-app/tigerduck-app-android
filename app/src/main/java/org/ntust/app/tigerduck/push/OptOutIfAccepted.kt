package org.ntust.app.tigerduck.push

import android.content.SharedPreferences
import kotlinx.coroutines.CancellationException

/**
 * Commits [optOut] to [prefs] under [key] only once [attempt] — the PATCH /
 * anonymous-register call that is supposed to make the backend agree —
 * completes without throwing. A [CancellationException] is rethrown rather
 * than treated as a failure, matching structured-concurrency expectations
 * (e.g. the owning `SettingsViewModel` being cleared mid-toggle).
 *
 * Extracted as a top-level function, instead of inlined in
 * [PushRegistrationService.updateServerPushOptOut], so this one invariant —
 * a rejected change must not leave the wrong value in storage — is
 * unit-testable by itself. [PushApiClient] and [AuthTokenManager] can't be
 * constructed in a plain JVM test (real OkHttp / Android-Keystore calls, and
 * this module has neither a mocking library nor Robolectric), so there is no
 * way to make the real [PushRegistrationService.updateServerPushOptOut] fail
 * on demand — but this function can be handed a fake [SharedPreferences] and
 * a lambda that throws.
 *
 * `updateServerPushOptOut` used to write [prefs] unconditionally *before*
 * attempting the call, on the theory that a failure would eventually
 * reconcile via the next `performRegister` / `DeviceRequests.announce`. That
 * silently contradicted `SettingsViewModel.setServerPushOn`'s
 * revert-and-Toast on failure, which tells the user the change did not take
 * effect while the persisted value kept the rejected one — surviving a
 * screen revisit or process death and still feeding `DeviceRequests.announce`'s
 * reconciliation. The rule: record a preference only once the thing it
 * claims has actually happened.
 *
 * `setServerPushOn`, through this function, is the switch that follows that
 * rule end to end, and the pattern to copy. `SettingsViewModel.pushCloudSyncEnabled`
 * only looks like it: its enable branch writes `cloudSyncEnabled` on success
 * alone, but its one enabling caller, the TigerSync master switch, has
 * already persisted the value through `AppState.cloudSyncEnabled` before
 * calling it, so a rejected enable still leaves the preference on.
 * `SyncContentScreen`'s six switches (syncAssignments /
 * syncAssignmentReminders / syncLiveActivity / syncCourses /
 * syncCourseColors / syncCourseNames) persist locally and then PATCH,
 * unconditionally and with no revert, so a rejected PATCH leaves them
 * silently and permanently diverged from the server — the exact defect this
 * function exists to remove.
 *
 * @return `null` on success, the causing [Throwable] on failure.
 */
internal suspend fun applyOptOutIfAccepted(
    prefs: SharedPreferences,
    key: String,
    optOut: Boolean,
    attempt: suspend () -> Unit,
): Throwable? = try {
    attempt()
    prefs.edit().putBoolean(key, optOut).apply()
    null
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    e
}
