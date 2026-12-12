package org.ntust.app.tigerduck.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import org.ntust.app.tigerduck.network.moodle.MoodleSite

/**
 * Points a debug build's Moodle at a developer's own Moodle over `adb shell am broadcast`, such as
 * the moodle-selfhost one at `https://localhost:8443`, with Moodle's own sign-in form in place of
 * NTUST's SSO:
 *
 * - `SET_MOODLE`: `site`, the site's https origin (no path, query or fragment), `token`, a web
 *   service token for the `moodle_mobile_app` service, and optionally `privatetoken`, the private
 *   token the browser's autologin key is asked with;
 * - `CLEAR_MOODLE`: back to NTUST's site.
 *
 * The site is kept ([DebugMoodleStore]) and applied to [MoodleSite] at once; [DebugMoodleSiteProvider]
 * applies it again at each start, before anything reads Moodle. Every Moodle call then goes to that
 * site with the token given; no Moodle token is harvested, no password is posted anywhere for one,
 * and the stored NTUST pair is left as it is, current again after a clear. A page or data already
 * loaded stays as it was: force-stop the app for a clean switch. The log names the site alone,
 * never a token.
 *
 * **Debug builds only**, as [DebugClockReceiver] is. The `<receiver>` is declared in
 * `app/src/debug/AndroidManifest.xml`, so `playRelease` and `fdroidRelease` have no such component
 * and no code that switches Moodle's site. It is exported, because a broadcast from the `shell` uid
 * cannot reach an unexported receiver; on a debug build that also means any app on the device
 * could point Moodle elsewhere, an accepted trade for a build that already ships a developer menu.
 */
class DebugMoodleReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext ?: context
        when (intent.action) {
            ACTION_CLEAR -> {
                if (!DebugMoodleStore.save(app, null)) Log.w(TAG, "could not forget the local Moodle; it may come back at the next start")
                MoodleSite.setLocalMoodle(null)
                Log.i(TAG, "Moodle -> ${MoodleSite.origin} (NTUST's)")
            }

            ACTION_SET -> {
                val moodle = intent.getStringExtra(EXTRA_SITE)?.let { site ->
                    MoodleSite.LocalMoodle.of(site, intent.getStringExtra(EXTRA_TOKEN).orEmpty(), intent.getStringExtra(EXTRA_PRIVATE_TOKEN))
                }
                if (moodle == null) {
                    Log.e(TAG, "ignoring SET_MOODLE: pass --es site https://host[:port] (no path or query) and --es token <wstoken>")
                    return
                }
                if (!DebugMoodleStore.save(app, moodle)) Log.w(TAG, "could not keep the local Moodle; it applies until the app stops")
                MoodleSite.setLocalMoodle(moodle)
                Log.i(TAG, "Moodle -> ${MoodleSite.origin} (token ${moodle.token.length} chars, private token ${moodle.privateToken?.let { "${it.length} chars" } ?: "none"})")
            }

            else -> Log.w(TAG, "unknown action ${intent.action}")
        }
    }

    internal companion object {
        const val TAG = "DebugMoodle"
        const val ACTION_SET = "org.ntust.app.tigerduck.debug.SET_MOODLE"
        const val ACTION_CLEAR = "org.ntust.app.tigerduck.debug.CLEAR_MOODLE"
        const val EXTRA_SITE = "site"
        const val EXTRA_TOKEN = "token"
        const val EXTRA_PRIVATE_TOKEN = "privatetoken"
    }
}
