// The assignments marked done, which the app no longer offers and DataMigration's step 9 to 10
// makes ignored. Works on the files alone, before DataCache is used, so their names are kept here
// as well.

package org.ntust.app.tigerduck.data

import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonParser
import org.ntust.app.tigerduck.data.cache.atomicWrite
import org.ntust.app.tigerduck.util.logSummary
import java.io.File
import java.io.IOException

internal object DoneMarksToIgnored {
    private const val TAG = "DataMigration"

    // Mirror DataCache.
    private const val IGNORED_FILE = "ignored_assignments.json"
    private const val DONE_FILE = "marked_completed_assignments.json"

    /**
     * Adds the assignments marked done in [userDataDir] to the ignored ones, and deletes their file.
     * False when a file could not be read or written, as with no storage left: both are as they
     * were, and the next call merges them. A file of no use as JSON holds no marks, as the app read
     * it. Nothing is queued for the backend: a released app that holds the mark itself would ask
     * about the "ignored" of another device, and the backend's `locally_completed` reads as ignored.
     * A done mark that waits in `unsent_marks.json` stays there and goes as it was made.
     *
     * Called again before each change of the ignored ones, so a move the update could not make is
     * made first, and the next launch cannot bring back a mark the student has taken off since.
     *
     * Both files are the school account's, in one folder that its sign-out wipes together, so the
     * merge puts no data where a sign-out still owed would miss it.
     */
    fun merge(userDataDir: File): Boolean {
        val doneFile = File(userDataDir, DONE_FILE)
        if (!doneFile.exists()) return true
        val ignoredFile = File(userDataDir, IGNORED_FILE)
        try {
            val done = ids(doneFile)
            val ignored = ids(ignoredFile)
            if (!ignored.containsAll(done)) {
                atomicWrite(ignoredFile, Gson().toJson((ignored + done).toList()))
                // It reports no failure.
                if (!ids(ignoredFile).containsAll(done)) return false
            }
        } catch (e: IOException) {
            Log.w(TAG, "Failed to move the done marks: ${e.logSummary()}")
            return false
        }
        // One left behind is read by nothing, and merged again it would bring back a mark undone since.
        if (!doneFile.delete()) Log.w(TAG, "Failed to delete ${doneFile.name}")
        return true
    }

    /** The ids [file] holds; none for one that is missing or cut short. */
    private fun ids(file: File): Set<String> {
        if (!file.exists()) return emptySet()
        val text = file.readText()
        return runCatching {
            JsonParser.parseString(text).asJsonArray.filterNot { it.isJsonNull }.mapTo(LinkedHashSet()) { it.asString }
        }.getOrDefault(emptySet())
    }
}
