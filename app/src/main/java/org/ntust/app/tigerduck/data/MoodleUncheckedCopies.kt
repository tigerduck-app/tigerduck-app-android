package org.ntust.app.tigerduck.data

import android.util.Log
import org.ntust.app.tigerduck.data.moodle.MoodleFileDownloads
import org.ntust.app.tigerduck.util.logSummary
import java.io.File
import java.io.IOException

/**
 * Builds before the key checks of tigerduck-app#1251 stored a course's Materials list, and every
 * downloaded course file under the name Moodle gave it, a post's and a submission's as well as a
 * material's, with neither checked for a private access key. [DataMigration]'s step from schema 7
 * deletes them: the list is fetched again, and a file downloads again when it is opened. Member
 * pictures, named by the app, and every other copy stay, and so does all this build keeps: its lists
 * say their schema and its downloads have a folder of their own, so a step tried again at each
 * launch, for a file that cannot be deleted, takes nothing of them. As iOS
 * `MoodleUncheckedCopiesPurgeMigration`.
 */
internal object MoodleUncheckedCopies {
    private const val TAG = "MoodleUncheckedCopies"

    // Mirrors DataCache, as DataMigration's names do.
    private const val RECORDS_DIR = "moodle"
    private const val COURSES_DIR = "courses"

    /** The list, and one a write left half done (`atomicWrite`). */
    private val MATERIALS_FILES = listOf("materials.json", "materials.json.tmp")
    private const val DOWNLOADS_DIR = "moodle_files"

    /** Where builds before the downloaded files kept the copies they opened. */
    private const val OPENED_DIR = "moodle_open"

    /** The Moodle cache's schema of the first lists that were checked, and how each file begins by it. */
    private const val CHECKED_SCHEMA = 7
    private val SCHEMA = Regex("""^\{"v":(\d+),""")

    /**
     * Deletes them from [cacheDir], DataCache's evictable folder, and [filesDir], the app's files
     * folder. False when one stays, or a folder could not be looked into: the next call tries again.
     */
    fun purge(cacheDir: File, filesDir: File): Boolean {
        var done = true
        fun folders(dir: File): List<File> {
            val found = dir.listFiles()
            if (found == null && dir.isDirectory) done = false
            return found.orEmpty().filter(File::isDirectory)
        }
        val lists = folders(File(cacheDir, RECORDS_DIR))
            .flatMap { account -> folders(File(account, COURSES_DIR)) }
            .flatMap { course -> MATERIALS_FILES.map { File(course, it) } }
            .filterNot(::isChecked)
        // An account's course folders went by the course's number; its member pictures, and this build's
        // downloads ([MoodleFileDownloads.FILES_DIR]), are beside them.
        val downloads = folders(File(filesDir, DOWNLOADS_DIR)).flatMap(::folders).filter { it.name.toIntOrNull() != null }
        for (copy in lists + downloads + File(cacheDir, OPENED_DIR)) {
            // Only the failure's class is logged: a file's name may be what was never checked.
            runCatching { if (copy.exists() && !copy.deleteRecursively()) throw IOException("not deleted") }
                .onFailure {
                    done = false
                    Log.w(TAG, "An unchecked Moodle copy stays: ${it.logSummary()}")
                }
        }
        return done
    }

    /** Whether [list] says it is of a schema whose lists were checked; one that cannot be read does not. */
    private fun isChecked(list: File): Boolean = runCatching {
        val start = list.bufferedReader().use { reader -> CharArray(32).let { String(it, 0, reader.read(it).coerceAtLeast(0)) } }
        SCHEMA.find(start)?.let { it.groupValues[1].toInt() >= CHECKED_SCHEMA } == true
    }.getOrDefault(false)
}
