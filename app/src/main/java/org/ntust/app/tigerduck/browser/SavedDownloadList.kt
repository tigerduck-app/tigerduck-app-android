package org.ntust.app.tigerduck.browser

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import androidx.core.net.toUri
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.ntust.app.tigerduck.util.logSummary

/** The browser's saved downloads, kept between runs of the app; newest first. */
interface SavedDownloadList {
    suspend fun load(): List<BrowserDownload>

    /** False when it was not, and [load] may still read what was there. */
    suspend fun save(downloads: List<BrowserDownload>): Boolean
}

/**
 * [SavedDownloadList] as a file of names, sizes and MediaStore addresses, never the files
 * themselves. One the student deleted elsewhere, which [isThere] no longer finds, is left out.
 */
class SavedDownloadFile(
    private val file: File,
    private val isThere: (Uri) -> Boolean,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : SavedDownloadList {
    override suspend fun load(): List<BrowserDownload> = withContext(io) {
        val entries = try {
            if (file.exists()) JSONArray(file.readText()) else return@withContext emptyList()
        } catch (e: Exception) {
            Log.w(TAG, "download list not read: ${e.logSummary()}")
            return@withContext emptyList()
        }
        (0 until entries.length()).mapNotNull { entries.optJSONObject(it)?.let(::read) }
    }

    private fun read(entry: JSONObject): BrowserDownload? {
        val uri = entry.optString(URI).ifEmpty { return null }.toUri()
        if (!isThere(uri)) return null
        return BrowserDownload(
            id = 0, fileName = entry.optString(NAME), mimeType = entry.optString(TYPE), bytes = entry.optLong(BYTES),
            state = BrowserDownload.State.DONE, uri = uri, showsCard = false,
        )
    }

    override suspend fun save(downloads: List<BrowserDownload>): Boolean = withContext(io) {
        val written = File(file.path + ".tmp")
        try {
            if (downloads.isEmpty()) {
                if (!written.delete() && written.exists()) written.writeText("")
                if (!file.delete() && file.exists()) file.writeText("[]")
                return@withContext true
            }
            val entries = JSONArray()
            for (download in downloads) {
                val uri = download.uri ?: continue
                entries.put(JSONObject().put(NAME, download.fileName).put(TYPE, download.mimeType).put(BYTES, download.bytes).put(URI, "$uri"))
            }
            written.writeText(entries.toString())
            written.renameTo(file).also { if (!it) Log.w(TAG, "download list not replaced") }
        } catch (e: Exception) {
            Log.w(TAG, "download list not saved: ${e.logSummary()}")
            false
        }
    }

    companion object {
        private const val TAG = "SavedDownloads"
        private const val NAME = "name"
        private const val TYPE = "type"
        private const val BYTES = "bytes"
        private const val URI = "uri"

        /** The app's: out of backups, as a MediaStore address is this phone's alone. */
        fun of(context: Context): SavedDownloadFile {
            val resolver = context.contentResolver
            return SavedDownloadFile(
                File(context.noBackupFilesDir, "browser_downloads.json"),
                isThere = { uri ->
                    runCatching {
                        resolver.query(uri, arrayOf(MediaStore.Downloads._ID), null, null, null)?.use { it.moveToFirst() } == true
                    }.getOrDefault(false)
                },
            )
        }
    }
}
