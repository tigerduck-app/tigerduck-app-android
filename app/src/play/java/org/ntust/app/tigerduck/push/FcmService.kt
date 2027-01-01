package org.ntust.app.tigerduck.push

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.MainActivityHost
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.notification.BackgroundSyncWorker
import org.ntust.app.tigerduck.notification.NotificationChannelRegistrar
import org.ntust.app.tigerduck.notification.NotificationChannels
import org.ntust.app.tigerduck.notification.NotificationGroup
import org.ntust.app.tigerduck.notification.brandedNotification
import org.ntust.app.tigerduck.penpal.PenPalTriggers
import org.ntust.app.tigerduck.serverpush.ServerPushIntentToken
import org.ntust.app.tigerduck.util.logSummary
import javax.inject.Inject

@AndroidEntryPoint
class FcmService : FirebaseMessagingService() {

    @Inject
    lateinit var registration: PushRegistrationService
    @Inject
    @ApplicationScope
    lateinit var scope: CoroutineScope
    @Inject
    lateinit var intentToken: ServerPushIntentToken
    @Inject
    lateinit var notificationChannels: NotificationChannelRegistrar
    @Inject
    lateinit var authService: AuthService
    @Inject
    lateinit var penPals: PenPalTriggers

    // Deprecated in firebase-messaging 25.1.2 with no replacement callback —
    // see the note in FcmBootstrap.start(). Suppressed rather than marked
    // @Deprecated, which would push the warning onto every caller of a
    // framework entry point we do not control.
    @Suppress("OVERRIDE_DEPRECATION")
    override fun onNewToken(token: String) {
        scope.launch { registration.update(token) }
    }

    // The backend must send data-only messages (no `notification` payload).
    // Messages with a `notification` payload bypass onMessageReceived when the
    // app is backgrounded/killed, so the deep-link PendingIntent below would
    // never be attached and tapping the notification would land on the home
    // screen instead of the article.
    override fun onMessageReceived(message: RemoteMessage) {
        if (message.notification != null) {
            // Falling back to notification.title/body would mask the real bug:
            // a `notification` payload causes Android to auto-display when the
            // app is backgrounded/killed, bypassing onMessageReceived entirely
            // and detaching the deep-link PendingIntent below — so the user
            // would silently land on the home screen instead of the article.
            Log.w(
                TAG,
                "Received FCM message with notification payload — deep-link will not work when backgrounded. Backend must send data-only messages.",
            )
        }
        val data = message.data
        if (!handlesPush(data["kind"], signedIn = authService.authState.value)) {
            Log.d(TAG, "Account push received while signed out — ignored")
            return
        }
        // Accept any case-variant the backend might emit ("true"/"True"/"TRUE")
        // plus "1"; anything else (including null) defaults to silent.
        val forceRing = data["force_ring"]?.lowercase() in setOf("true", "1")
        when (data["kind"]) {
            "sync_trigger" -> {
                Log.d(TAG, "Silent sync trigger received — requesting background sync")
                BackgroundSyncWorker.requestSync(this)
                return
            }
            "custom_push_bulletin" -> {
                val bulletinId = data["bulletin_id"]?.toIntOrNull() ?: return
                val title = data["title"].orEmpty()
                val body = data["body"].orEmpty()
                val channelId =
                    if (forceRing) NotificationChannels.BULLETINS_SOUND
                    else NotificationChannels.BULLETINS_SILENT
                showBulletinNotification(bulletinId, title, body, channelId, forceRing)
            }
            "custom_push_popup" -> {
                val nid = data["notification_id"] ?: return
                val title = data["title"].orEmpty()
                val body = data["body"].orEmpty()
                showServerPopupNotification(nid, title, body, forceRing)
            }
            in PenPalPush.KINDS -> {
                // The open pages show it too, without a pull to refresh.
                penPals.pushArrived()
                PenPalPush.of(data)?.let { showPenPalNotification(it) }
            }
            "reauth_required" -> {
                val title = data["title"].orEmpty()
                val body = data["body"].orEmpty()
                // The server always carries the copy; a missing string means
                // the backend misfired, and a blank notification is worse than
                // none — that blank row is exactly the old behaviour being
                // fixed here.
                if (title.isBlank() || body.isBlank()) {
                    Log.w(TAG, "reauth_required push arrived without copy — dropping")
                    return
                }
                showReauthNotification(title, body)
            }
            else -> {
                // Legacy / scraped subscription bulletins. Route through the
                // pre-existing BULLETINS channel so any per-channel mute or
                // sound override the user set on prior versions is preserved
                // — BULLETINS_SOUND is reserved for operator one-offs.
                val bulletinId = data["bulletin_id"]?.toIntOrNull() ?: return
                val title = data["title"] ?: return
                val body = data["body"].orEmpty()
                showBulletinNotification(
                    bulletinId,
                    title,
                    body,
                    NotificationChannels.BULLETINS,
                    forceRing = true,
                )
            }
        }
    }

    // Checked: areNotificationsEnabled() returns early, which lint does not count.
    @SuppressLint("MissingPermission")
    private fun showBulletinNotification(
        id: Int,
        title: String,
        body: String,
        channelId: String,
        forceRing: Boolean,
    ) {
        val intent = Intent(
            Intent.ACTION_VIEW,
            "tigerduck://announcement/$id".toUri(),
            this,
            MainActivityHost::class.java,
        ).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            id,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val manager = NotificationManagerCompat.from(this)
        // Some OEMs throw SecurityException from notify() when the runtime
        // POST_NOTIFICATIONS permission is denied; an uncaught throw here
        // would crash FirebaseMessagingService and the whole process.
        if (!manager.areNotificationsEnabled()) return
        notificationChannels.ensureRegistered()
        // The full-colour logo as the large icon gives the brand a presence in
        // the body, where the shade doesn't already show it; see
        // brandedNotification.
        val notification = brandedNotification(channelId, withLargeIcon = true)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .setPriority(
                if (forceRing) NotificationCompat.PRIORITY_HIGH
                else NotificationCompat.PRIORITY_DEFAULT,
            )
            .setGroup(NotificationGroup.OTHER.key)
            .build()
        // The summary only once there is something under it, or a failed
        // notify leaves it standing as an empty row.
        runCatching { manager.notify(id, notification) }
            .onSuccess { NotificationGroup.OTHER.postSummary(this) }
            .onFailure { Log.w(TAG, "notify failed for bulletin $id: ${it.logSummary()}") }
    }

    // Checked: areNotificationsEnabled() returns early, which lint does not count.
    @SuppressLint("MissingPermission")
    private fun showServerPopupNotification(
        notificationId: String,
        title: String,
        body: String,
        forceRing: Boolean,
    ) {
        // Encode the id as a single path segment so any URI-reserved char
        // (`?`, `/`, `#`, `&`) in a backend-issued id can't shift query
        // boundaries and corrupt MainActivityHost.handleServerPushIntent's parse.
        // Title / body are carried in full: a prior cap of 256 chars left the
        // notification shade showing more than the in-app AlertDialog, which
        // truncated mid-instruction.
        val encoded = Uri.encode(notificationId) +
            "?title=${Uri.encode(title)}" +
            "&body=${Uri.encode(body)}"
        val intent = Intent(
            Intent.ACTION_VIEW,
            "tigerduck://server-push/$encoded".toUri(),
            this,
            MainActivityHost::class.java,
        ).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            // Stamp the PendingIntent so MainActivityHost can tell it apart from
            // an explicit intent crafted by another installed app — MainActivityHost
            // is the exported launcher, so the deep-link path would otherwise
            // accept attacker-chosen title / body.
            putExtra(ServerPushIntentToken.EXTRA_NAME, intentToken.value)
        }
        // PendingIntent equality uses Intent.filterEquals, which compares the
        // Data URI — distinct nids already yield distinct PendingIntents
        // regardless of requestCode, so hashCode collisions here are benign.
        val pi = PendingIntent.getActivity(
            this,
            notificationId.hashCode(),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val manager = NotificationManagerCompat.from(this)
        if (!manager.areNotificationsEnabled()) return
        notificationChannels.ensureRegistered()
        val channelId =
            if (forceRing) NotificationChannels.BULLETINS_SOUND
            else NotificationChannels.BULLETINS_SILENT
        // Same large icon as the bulletin path; see showBulletinNotification.
        val notification = brandedNotification(channelId, withLargeIcon = true)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .setPriority(
                if (forceRing) NotificationCompat.PRIORITY_HIGH
                else NotificationCompat.PRIORITY_DEFAULT,
            )
            .setGroup(NotificationGroup.OTHER.key)
            .build()
        // Use the raw notificationId as the notify() tag with a fixed int id
        // so distinct nids never collide in the shade — relying on
        // nid.hashCode() as the int id alone would let two different popups
        // overwrite each other on a 32-bit hash collision.
        runCatching { manager.notify(notificationId, NOTIFY_ID_SERVER_POPUP, notification) }
            .onSuccess { NotificationGroup.OTHER.postSummary(this) }
            .onFailure { Log.w(TAG, "notify failed for a server popup: ${it.logSummary()}") }
    }

    /**
     * Fixed id: a second reauth notice replaces the first rather than
     * stacking. The account is either broken or it isn't — one row says
     * that as well as five.
     */
    // Checked: areNotificationsEnabled() returns early, which lint does not count.
    @SuppressLint("MissingPermission")
    private fun showReauthNotification(title: String, body: String) {
        val pendingIntent = PendingIntent.getActivity(
            this,
            REAUTH_NOTIFICATION_ID,
            reauthIntent(),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val manager = NotificationManagerCompat.from(this)
        if (!manager.areNotificationsEnabled()) return
        notificationChannels.ensureRegistered()
        // Same large icon as the bulletin path; see showBulletinNotification.
        val notification = brandedNotification(NotificationChannels.SYSTEM, withLargeIcon = true)
            // Title and body are rendered server-side in the device's
            // language; the client must never compose its own copy here.
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setGroup(NotificationGroup.OTHER.key)
            .build()
        runCatching { manager.notify(REAUTH_NOTIFICATION_ID, notification) }
            .onSuccess { NotificationGroup.OTHER.postSummary(this) }
            .onFailure { Log.w(TAG, "notify failed for reauth: ${it.logSummary()}") }
    }

    /** Under the pairing's own tag, so a request accepted takes its request's place in the shade. */
    // Checked: areNotificationsEnabled() returns early, which lint does not count.
    @SuppressLint("MissingPermission")
    private fun showPenPalNotification(push: PenPalPush) {
        val pendingIntent = PendingIntent.getActivity(
            this,
            push.tag.hashCode(),
            penPalIntent(push),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val manager = NotificationManagerCompat.from(this)
        if (!manager.areNotificationsEnabled()) return
        notificationChannels.ensureRegistered()
        val notification = brandedNotification(NotificationChannels.SYSTEM, withLargeIcon = true)
            .setContentTitle(push.title)
            .setContentText(push.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(push.body))
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setGroup(NotificationGroup.OTHER.key)
            .build()
        runCatching { manager.notify(push.tag, NOTIFY_ID_PEN_PAL, notification) }
            .onSuccess { NotificationGroup.OTHER.postSummary(this) }
            .onFailure { Log.w(TAG, "notify failed for a pen pal push: ${it.logSummary()}") }
    }

    companion object {
        const val CHANNEL_ID = NotificationChannels.BULLETINS
        private const val TAG = "FcmService"
        // Fixed notify() id paired with per-popup tag (notificationId) so
        // the (tag, id) pair stays unique without hashing collision risk.
        private const val NOTIFY_ID_SERVER_POPUP = 1
        // Paired with [PenPalPush.tag], as the popups' is with theirs.
        private const val NOTIFY_ID_PEN_PAL = 2
        // Negative so it can never collide with the bulletin namespace, which
        // is keyed by positive `bulletin_id` values.
        private const val REAUTH_NOTIFICATION_ID = -1001
    }
}

/**
 * The reauth notice's tap. `tigerduck://home` is not a link the app opens (AppLink.parse takes
 * only `announcement`, `assignment`, `classtable` and `library`), so it opens the app as the
 * launcher does, at MainActivityHost by name: the launcher's own entry is an app icon's alias
 * ([org.ntust.app.tigerduck.appicon.LauncherIcons]), which a later pick of another icon turns off.
 */
internal fun Context.reauthIntent(): Intent =
    Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClass(this, MainActivityHost::class.java)
        .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
