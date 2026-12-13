package org.ntust.app.tigerduck.network.moodle

import android.content.Context

/**
 * The local Moodle a debug build is to use from its next start, in a preferences file of its own,
 * apart from every account's, so NTUST's stored tokens are never written. Settings › Developer ›
 * Moodle backend and `DebugMoodleReceiver` write it (through `MoodleSiteChange`), and the page reads
 * it back to show; only the debug build's `DebugMoodleSiteProvider` applies it, at start, handing it
 * to [MoodleSite]. A release build reaches neither writer nor the page, and has no provider. The tokens are a
 * developer's own Moodle's, kept as plainly as the rest of the debug tools' state.
 */
object LocalMoodleStore {
    const val FILE = "debug_moodle"

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** What was kept, or null for NTUST's site: nothing kept, or something no longer valid. */
    fun load(context: Context): MoodleSite.LocalMoodle? {
        val prefs = prefs(context)
        val site = prefs.getString(KEY_SITE, null) ?: return null
        val token = prefs.getString(KEY_TOKEN, null) ?: return null
        return MoodleSite.LocalMoodle.of(site, token, prefs.getString(KEY_PRIVATE_TOKEN, null), prefs.getString(KEY_CERT_SHA256, null))
    }

    /** Keeps [moodle], or with null keeps nothing; true once it is on disk. */
    fun save(context: Context, moodle: MoodleSite.LocalMoodle?): Boolean {
        val editor = prefs(context).edit()
        if (moodle == null) {
            editor.remove(KEY_SITE).remove(KEY_TOKEN).remove(KEY_PRIVATE_TOKEN).remove(KEY_CERT_SHA256)
        } else {
            editor.putString(KEY_SITE, MoodleSite.originOf(moodle.origin))
            editor.putString(KEY_TOKEN, moodle.token)
            editor.putString(KEY_PRIVATE_TOKEN, moodle.privateToken)
            editor.putString(KEY_CERT_SHA256, moodle.certSha256)
        }
        // At once: the process stops right after, and the next start reads it.
        return editor.commit()
    }

    private const val KEY_SITE = "site"
    private const val KEY_TOKEN = "token"
    private const val KEY_PRIVATE_TOKEN = "private_token"
    private const val KEY_CERT_SHA256 = "cert_sha256"
}
