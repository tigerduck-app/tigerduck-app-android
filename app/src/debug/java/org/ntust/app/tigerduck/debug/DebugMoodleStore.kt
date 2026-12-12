package org.ntust.app.tigerduck.debug

import android.content.Context
import org.ntust.app.tigerduck.network.moodle.MoodleSite

/**
 * The local Moodle a debug build is pointed at, kept across starts in a preferences file of its
 * own, apart from every account's, so NTUST's stored tokens are never written. Its tokens are a
 * developer's own Moodle's, kept as plainly as the rest of the debug tools' state: this file is
 * in `app/src/debug` alone, and no release build has it.
 */
internal object DebugMoodleStore {
    const val FILE = "debug_moodle"

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** What was kept, or null for NTUST's site: nothing kept, or something no longer valid. */
    fun load(context: Context): MoodleSite.LocalMoodle? {
        val prefs = prefs(context)
        val site = prefs.getString(KEY_SITE, null) ?: return null
        val token = prefs.getString(KEY_TOKEN, null) ?: return null
        return MoodleSite.LocalMoodle.of(site, token, prefs.getString(KEY_PRIVATE_TOKEN, null))
    }

    /** Keeps [moodle], or with null keeps nothing; true once it is on disk. */
    fun save(context: Context, moodle: MoodleSite.LocalMoodle?): Boolean {
        val editor = prefs(context).edit()
        if (moodle == null) {
            editor.remove(KEY_SITE).remove(KEY_TOKEN).remove(KEY_PRIVATE_TOKEN)
        } else {
            editor.putString(KEY_SITE, MoodleSite.originOf(moodle.origin))
            editor.putString(KEY_TOKEN, moodle.token)
            editor.putString(KEY_PRIVATE_TOKEN, moodle.privateToken)
        }
        // At once: the process may be stopped right after a broadcast, and the next start reads it.
        return editor.commit()
    }

    private const val KEY_SITE = "site"
    private const val KEY_TOKEN = "token"
    private const val KEY_PRIVATE_TOKEN = "private_token"
}
