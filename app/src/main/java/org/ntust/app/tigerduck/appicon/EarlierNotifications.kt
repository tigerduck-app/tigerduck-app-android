package org.ntust.app.tigerduck.appicon

import android.content.Context
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import org.ntust.app.tigerduck.util.logSummary

/**
 * The app's notifications still in the shade from before this build was installed, which
 * [LauncherIcons] takes down before a pick turns the default's alias,
 * `org.ntust.app.tigerduck.MainActivity`, off. Every build before the icons opened the app by that
 * name, a notification's tap among them, and a tap that names an alias turned off opens nothing.
 * This build's taps name MainActivityHost, which is never turned off.
 *
 * Told by when each was posted against the install's time: one this build posted again since
 * carries this build's tap. An update takes an app's notifications down on the phones tried, as it
 * stops the app; this is for a phone that keeps them. One of a later build's, kept by such a phone
 * across its own update, goes too: nothing public tells the activity a notification's tap names.
 */
internal object EarlierNotifications {

    fun cancel(context: Context) {
        try {
            val installed = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
            val manager = NotificationManagerCompat.from(context)
            manager.activeNotifications.filter { it.postTime < installed }.forEach { manager.cancel(it.tag, it.id) }
        } catch (e: Exception) {
            Log.w(TAG, "could not take down the notifications from before the update: ${e.logSummary()}")
        }
    }

    private const val TAG = "EarlierNotifications"
}
