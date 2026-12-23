package org.ntust.app.tigerduck.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Makes Home snow whatever the portal says ([HomeSnowOverride]), over `adb shell am broadcast`, for
 * a phone check of the snow (tigerduck-app-android#957) without the portal's Snow switch, which
 * every user would see:
 *
 * ```
 * adb shell am broadcast -a org.ntust.app.tigerduck.debug.SET_SNOW -p org.ntust.app.tigerduck
 * adb shell am broadcast -a org.ntust.app.tigerduck.debug.CLEAR_SNOW -p org.ntust.app.tigerduck
 * ```
 *
 * (`-p org.ntust.app.tigerduck.fdroid` for the F-Droid build.) Kept across restarts until cleared;
 * Home picks it up at once. **Debug builds only**: declared in `app/src/debug/AndroidManifest.xml`,
 * and, like [DebugMoodleReceiver], only a sender holding `android.permission.DUMP` reaches it, which
 * the shell does and no app can.
 */
class DebugSnowReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) = handle(context, intent)

    internal companion object {
        const val TAG = "DebugSnow"
        const val ACTION_SET = "org.ntust.app.tigerduck.debug.SET_SNOW"
        const val ACTION_CLEAR = "org.ntust.app.tigerduck.debug.CLEAR_SNOW"

        fun handle(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_SET -> {
                    HomeSnowOverride.set(context, true)
                    Log.i(TAG, "Home snows whatever the portal says")
                }
                ACTION_CLEAR -> {
                    HomeSnowOverride.set(context, false)
                    Log.i(TAG, "Home snows as the portal says")
                }
                else -> Log.w(TAG, "unknown action ${intent.action}")
            }
        }
    }
}
