package org.ntust.app.tigerduck.data

import android.util.Log
import org.ntust.app.tigerduck.util.logSummary
import java.io.File
import java.io.IOException

/**
 * Builds before the key checks of tigerduck-app#1251 stored a course's Materials list, and every
 * downloaded course file under the name Moodle gave it, a post's and a submission's as well as a
 * material's, with neither checked for a private access key. [DataMigration]'s step from schema 7
 * deletes them, once: the list is fetched again, and a file downloads again when it is opened.
 * Member pictures, named by the app, and every other copy stay. As iOS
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

    /** Deletes them from [cacheDir], DataCache's evictable folder, and [filesDir], the app's files folder. */
    fun purge(cacheDir: File, filesDir: File) {
        val lists = folders(File(cacheDir, RECORDS_DIR))
            .flatMap { account -> folders(File(account, COURSES_DIR)) }
            .flatMap { course -> MATERIALS_FILES.map { File(course, it) } }
        // An account's course folders go by the course's number; its member pictures are beside them.
        val downloads = folders(File(filesDir, DOWNLOADS_DIR)).flatMap(::folders).filter { it.name.toIntOrNull() != null }
        for (copy in lists + downloads + File(cacheDir, OPENED_DIR)) {
            // Only the failure's class is logged: a file's name may be what was never checked.
            runCatching { if (copy.exists() && !copy.deleteRecursively()) throw IOException("not deleted") }
                .onFailure { Log.w(TAG, "An unchecked Moodle copy stays: ${it.logSummary()}") }
        }
    }

    private fun folders(dir: File): List<File> = dir.listFiles().orEmpty().filter(File::isDirectory)
}
