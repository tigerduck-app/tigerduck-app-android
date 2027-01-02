package org.ntust.app.tigerduck.ui.screen.files

import android.content.Context
import java.io.File

/**
 * The folders archive viewers take files out into, one each, under `cache/archive_entries`,
 * which the app's FileProvider hands out (`res/xml/file_provider_paths.xml`). An open viewer
 * holds its folder, and the one its own archive was taken out into, so neither is swept.
 */
internal object ArchiveCache {
    private const val DIR = "archive_entries"
    private const val DAY_MILLIS = 24L * 60 * 60 * 1000

    /** How many open viewers hold each folder. */
    private val held = HashMap<File, Int>()

    @Synchronized
    fun open(folder: File) {
        held.merge(folder.absoluteFile, 1, Int::plus)
    }

    /** Lets go of [folder] once; true when no open viewer holds it any more. */
    @Synchronized
    fun close(folder: File): Boolean {
        val key = folder.absoluteFile
        val left = (held[key] ?: 0) - 1
        if (left > 0) held[key] = left else held.remove(key)
        return left <= 0
    }

    @Synchronized
    private fun isHeld(folder: File) = folder.absoluteFile in held

    fun root(context: Context): File = File(context.cacheDir, DIR)

    /**
     * The viewer's folder a file the FileProvider hands out at [path] was taken out into, or null
     * for any other file: `/archive_entries/<folder>/<file>`, and nothing climbing out of it.
     */
    fun folderHolding(path: String?, cacheDir: File): File? {
        val parts = path?.trim('/')?.split('/') ?: return null
        if (parts.size < 3 || parts[0] != DIR) return null
        val session = parts[1].takeIf { it.isNotEmpty() && it != "." && it != ".." } ?: return null
        return File(File(cacheDir, DIR), session)
    }

    /** The most a viewer keeps taken out at once: past it, the files taken out longest ago go. */
    const val MAX_FOLDER_BYTES = 512L shl 20

    /**
     * The largest archive read through a stream, copied first: files are read where they are, at
     * any size. With the largest file taken out, it fits [MAX_FOLDER_BYTES], as neither is trimmed.
     */
    const val MAX_STREAM_COPY_BYTES = 256L shl 20

    fun folder(context: Context, session: String): File = File(File(context.cacheDir, DIR), session).apply { mkdirs() }

    /** The copy of an archive read through a stream ([archiveSource]): read again on every tap. */
    const val STREAM_COPY = "archive"

    /** [folder] within [maxBytes]: the files taken out longest ago go first, [newest] never, nor a [STREAM_COPY]. */
    fun trim(folder: File, newest: File, maxBytes: Long = MAX_FOLDER_BYTES) {
        val files = folder.listFiles()?.filter { it.isFile }.orEmpty()
        var total = files.sumOf { it.length() }
        for (old in files.filter { it != newest && it.name != STREAM_COPY }.sortedBy { it.lastModified() }) {
            if (total <= maxBytes) return
            total -= old.length()
            old.delete()
        }
    }

    /** Folders under [root] a viewer the system closed without telling it left behind: a day on, they go, unless held. */
    fun sweep(root: File, keep: File, now: Long = System.currentTimeMillis()) {
        root.listFiles()?.forEach { old ->
            if (old != keep && !isHeld(old) && now - old.lastModified() > DAY_MILLIS) old.deleteRecursively()
        }
    }
}
