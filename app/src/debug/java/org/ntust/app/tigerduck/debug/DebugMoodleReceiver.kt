package org.ntust.app.tigerduck.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Process
import android.util.Log
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import org.ntust.app.tigerduck.network.moodle.MoodleSite
import org.ntust.app.tigerduck.shared.tls.TrustedLeaf
import org.ntust.app.tigerduck.ui.screen.debug.MoodleSiteChange

/**
 * Points a debug build's Moodle at a developer's own Moodle over `adb shell am broadcast`, for
 * scripts such as moodle-selfhost's `./moodle app android`; Settings › Developer › Moodle backend is
 * the same by hand. The site uses Moodle's own sign-in form, not NTUST's SSO.
 *
 * - `SET_MOODLE`: `site`, the site's https origin (no path, query or fragment), `token`, a web
 *   service token for the `moodle_mobile_app` service, optionally `privatetoken`, the private
 *   token the browser's autologin key is asked with, and optionally `certsha256`, the SHA-256 of
 *   the leaf certificate the site serves (64 lowercase hex), trusted for that origin alone when the
 *   device does not trust it; refused for NTUST's, TigerDuck's or a pinned host;
 * - `CLEAR_MOODLE`: back to NTUST's site.
 *
 * It only keeps the setting ([MoodleSiteChange]: a move to another site or token signs the school
 * account out first, so NTUST's and the local site's records never mix) and then stops the process.
 * Nothing changes in the running process: [DebugMoodleSiteProvider] applies the setting at the next
 * start, before anything reads Moodle, so no request, cache, cooldown or page of the old site lives
 * on into the new one. A sign-out the stop cuts short is finished at that start, as any is. The log
 * names the site alone, never a token.
 *
 * **Debug builds only**, as [DebugClockReceiver] is: declared in `app/src/debug/AndroidManifest.xml`,
 * so no release build has it. It is exported, as a broadcast from the `shell` uid cannot reach an
 * unexported receiver, but only to a sender holding `android.permission.DUMP`. The shell holds it
 * (`com.android.shell` is granted DUMP), so `adb shell am broadcast` reaches it. DUMP is
 * signature|privileged|development (protectionLevel 0x32 in the framework manifest): an app is never
 * granted it at install, only by a `pm grant` from adb, so no app on the device can point Moodle,
 * and the tokens the app sends it, elsewhere on its own.
 */
class DebugMoodleReceiver : BroadcastReceiver() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    internal interface Deps {
        fun moodleSiteChange(): MoodleSiteChange
    }

    override fun onReceive(context: Context, intent: Intent) {
        val change = EntryPointAccessors.fromApplication(context.applicationContext, Deps::class.java).moodleSiteChange()
        if (handle(intent, change)) Process.killProcess(Process.myPid())
    }

    internal companion object {
        const val TAG = "DebugMoodle"
        const val ACTION_SET = "org.ntust.app.tigerduck.debug.SET_MOODLE"
        const val ACTION_CLEAR = "org.ntust.app.tigerduck.debug.CLEAR_MOODLE"
        const val EXTRA_SITE = "site"
        const val EXTRA_TOKEN = "token"
        const val EXTRA_PRIVATE_TOKEN = "privatetoken"
        const val EXTRA_CERT_SHA256 = "certsha256"

        /** Keeps what [intent] asks through [change]; true once kept, when the process is to stop. */
        fun handle(intent: Intent, change: MoodleSiteChange): Boolean {
            val target = when (intent.action) {
                ACTION_CLEAR -> null
                ACTION_SET -> {
                    val pin = intent.getStringExtra(EXTRA_CERT_SHA256)
                    if (pin != null && !TrustedLeaf.isSha256(pin)) {
                        Log.e(TAG, "ignoring SET_MOODLE: --es certsha256 takes the leaf's SHA-256 as 64 lowercase hex")
                        return false
                    }
                    intent.getStringExtra(EXTRA_SITE)?.let { site ->
                        MoodleSite.LocalMoodle.of(site, intent.getStringExtra(EXTRA_TOKEN).orEmpty(), intent.getStringExtra(EXTRA_PRIVATE_TOKEN), pin)
                    } ?: run {
                        Log.e(TAG, "ignoring SET_MOODLE: pass --es site https://host[:port] (no path or query) and --es token <wstoken>; no certsha256 for NTUST's or TigerDuck's hosts")
                        return false
                    }
                }
                else -> {
                    Log.w(TAG, "unknown action ${intent.action}")
                    return false
                }
            }
            val moves = change.moves(target)
            val applied = change.apply(target)
            if (!applied.kept) {
                val after = if (applied.signedOut) "; the school account was signed out, and the app stays on the old site" else "; nothing changes"
                Log.e(TAG, "could not keep the Moodle backend$after")
                return false
            }
            val site = target?.let { MoodleSite.originOf(it.origin) } ?: "${MoodleSite.NTUST_ORIGIN} (NTUST's)"
            val tokens = target?.let {
                " (token ${it.token.length} chars, private token ${it.privateToken?.let { p -> "${p.length} chars" } ?: "none"}, ${if (it.certSha256 != null) "pinned" else "no pin"})"
            }.orEmpty()
            Log.i(TAG, "Moodle -> $site$tokens from the next start${if (moves) "; the school account signs out if one is signed in" else ""}; stopping the app")
            return true
        }
    }
}
