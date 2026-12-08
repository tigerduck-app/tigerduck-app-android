package org.ntust.app.tigerduck.push

import android.content.Context
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.ntust.app.tigerduck.auth.AuthTokenManager
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.notification.AppPermission
import org.ntust.app.tigerduck.notification.SystemPermissions
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.util.logSummary
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The notification permission as the backend takes it (`notification_permission`, backend 4.10.0),
 * which the portal's Student page and push check read, as iOS's `NotificationPermissionReport`:
 * "allowed" while the app may post notifications ([enabled]), "denied" once it may not; never
 * iOS's "provisional", which Android has not. Null while the app may still ask for the permission
 * it has never been answered on ([canAsk], Android 13 on): notifications are off before the first
 * ask, and that is no refusal. The backend keeps its value for a null.
 */
internal fun notificationPermission(enabled: Boolean, canAsk: Boolean): String? = when {
    enabled -> "allowed"
    canAsk -> null
    else -> "denied"
}

/**
 * Tells the backend the notification permission ([current]): every account registration carries it
 * ([DeviceRequests.versionRequest]) and is kept as sent once it lands ([registering]), and at each
 * return to the app ([sendIfChanged]) a change since is sent with the preferences PATCH. Both
 * flavors: F-Droid has no push, but the app posts its own reminders and mail notifications, and the
 * portal reads the field for every device.
 *
 * What was last sent is kept as iOS's `notificationPermissionReported` is, "not_asked" for a
 * registration that carried none, but in memory and for the sign-in it went under: a sign-out
 * deletes that sign-in's row, and the next one's gets the permission at its first return, on
 * F-Droid too, where no registration with a token follows a sign-in. A new process reports once.
 */
@Singleton
class NotificationPermissionReport internal constructor(
    private val read: () -> String?,
    private val deviceId: () -> String,
    private val api: PushApiClient,
    /** Whether a backend session is stored: none signed out, nor in the demo, which has none. */
    private val hasSession: () -> Boolean,
    /** Whether the student has been through onboarding and its privacy page, as every registration waits for. */
    private val consented: () -> Boolean,
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        permissions: SystemPermissions,
        identity: PushIdentity,
        api: PushApiClient,
        auth: AuthTokenManager,
        prefs: AppPreferences,
    ) : this(
        {
            notificationPermission(
                // Both: the permission (Android 13 on), and the app's own switch in the system settings.
                enabled = permissions.isGranted(AppPermission.NOTIFICATIONS) &&
                    NotificationManagerCompat.from(context).areNotificationsEnabled(),
                canAsk = permissions.canPromptForNotifications(),
            )
        },
        identity::uuid,
        api,
        { auth.isLoggedIn },
        { prefs.hasCompletedOnboarding },
    )

    // One send at a time, a report or a registration, so the backend takes them in the order what
    // they sent is kept, and two returns close together send one report.
    private val sending = Mutex()

    // What was last sent, and the sign-in it went under. Guarded by [sending].
    private var reported: Pair<SignIn, String>? = null

    private fun reportedUnder(signIn: SignIn): String? = reported?.takeIf { it.first === signIn }?.second

    private fun keep(permission: String, signIn: SignIn) {
        signIn.ifCurrent { reported = signIn to permission }
    }

    /** The permission as a request made now carries it. */
    fun current(): String? = read()

    /**
     * Sends [request], a registration of the account, under [signIn] by [send], with the permission
     * as it stands when it goes, and keeps that as sent once it landed, as iOS's `register` does: the
     * backend holds it now, or, for none, still waits for the first one known. Kept only while
     * [signIn] stands: a departed account's row is not the one the next report goes to. Sent when no
     * report is on the wire, and read again then: one built before a report changed the permission
     * would otherwise put the older one on the backend after it, and keep it over the report's.
     */
    suspend fun <T> registering(
        request: DeviceRegisterRequest,
        signIn: SignIn,
        send: suspend (DeviceRegisterRequest, SignIn) -> T,
    ): T = sending.withLock {
        val sent = request.copy(notificationPermission = read())
        send(sent, signIn).also { keep(sent.notificationPermission ?: NOT_ASKED, signIn) }
    }

    /**
     * At a return to the app, as iOS's `sendIfChanged`: sends the permission under [signIn] when it
     * is known and differs from the one last sent, with a session only, and once the student has
     * been through onboarding, as the version report waits for. A failure is logged and left
     * for the next return; one report at a time. Unlike iOS, also when no registration has landed
     * yet: F-Droid registers with its version report alone, which goes only after an update. A
     * PATCH the backend has no row for yet fails, and the next return sends it again.
     */
    suspend fun sendIfChanged(signIn: SignIn) = sending.withLock {
        val permission = read() ?: return@withLock
        if (permission == reportedUnder(signIn) || !hasSession() || !consented()) return@withLock
        try {
            api.updateDevicePreferences(deviceId(), signIn, notificationPermission = permission)
            keep(permission, signIn)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "notification permission PATCH failed: ${e.logSummary()}")
        }
    }

    private companion object {
        const val TAG = "Push.Permission"
        const val NOT_ASKED = "not_asked"
    }
}
