package org.ntust.app.tigerduck.debug

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.util.Log
import org.ntust.app.tigerduck.network.moodle.LocalMoodleStore
import org.ntust.app.tigerduck.network.moodle.MoodleSite

/**
 * Applies the local Moodle a debug build was pointed at ([LocalMoodleStore], kept by Settings ›
 * Developer › Moodle backend or [DebugMoodleReceiver]) at each start of the process, the only time
 * the site changes. A provider is created before `Application.onCreate`, so the override is in place before
 * Hilt builds anything or a worker, a widget or a screen reads Moodle; its high `initOrder` puts it
 * ahead of the other providers too. It serves nothing: every call answers empty.
 *
 * **Debug builds only**: declared, not exported, in `app/src/debug/AndroidManifest.xml`, so no
 * release build has it, and main code has no hook of its own.
 */
class DebugMoodleSiteProvider : ContentProvider() {

    override fun onCreate(): Boolean {
        val moodle = context?.let(LocalMoodleStore::load) ?: return true
        MoodleSite.setLocalMoodle(moodle)
        Log.i(DebugMoodleReceiver.TAG, "Moodle -> ${MoodleSite.origin} (kept from before)")
        return true
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
