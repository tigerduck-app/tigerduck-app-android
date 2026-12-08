package org.ntust.app.tigerduck.crash

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/**
 * The crash reports kept on the phone until the backend takes or refuses them, in their own folder
 * (`noBackupFilesDir/crash_reports/`): at most [KEPT], the oldest dropped first, as iOS's
 * `pendingCrashReports`, and none older than the backend's year, which it would drop. A sign-out
 * drops them all ([clear]): the launches that made them were the departing account's.
 *
 * The uncaught handler writes each crash to a file of its own as the process dies ([writeUncaught]),
 * without the lock, and the next launch takes those files up into the list ([takeUpUncaught]).
 * Everything else runs under one lock, so a sign-out's [clear] is never undone by a write that
 * read the list before it.
 */
internal class PendingCrashReports(private val dir: File, private val clock: () -> Long) {

    private val lock = Any()
    private val listFile get() = File(dir, LIST)

    /**
     * Writes [report] for the next launch, synchronously and alone, as the process is about to die:
     * to a temporary file, synced, then renamed, so a launch never reads half of one. Not past
     * [KEPT] files, so a crash at every start cannot fill the disk. Throws when it cannot write.
     */
    fun writeUncaught(report: CrashReport) {
        if (!dir.isDirectory && !dir.mkdirs()) error("no folder for crash reports")
        val waiting = dir.list()?.count { it.startsWith(UNCAUGHT) && it.endsWith(JSON) } ?: 0
        if (waiting >= KEPT) return
        val name = "$UNCAUGHT${report.id}$JSON"
        val temporary = File(dir, "$name$TEMPORARY")
        FileOutputStream(temporary).use { out ->
            out.write(report.toJson().toString().toByteArray())
            out.fd.sync()
        }
        if (!temporary.renameTo(File(dir, name))) temporary.delete()
    }

    /**
     * Takes the crashes the handler wrote into the list, oldest first, and deletes their files.
     * A handler's temporary file is deleted only once it is [STALE_MS] old: a crash on another
     * thread may be writing it now, as in a crash loop at launch, and takes no lock to wait on.
     */
    fun takeUpUncaught() = synchronized(lock) {
        val files = dir.listFiles().orEmpty()
        val written = files.filter { it.name.startsWith(UNCAUGHT) && it.name.endsWith(JSON) }
        val reports = written.mapNotNull(::read).sortedWith(compareBy({ it.occurredAtMs }, { it.id }))
        if (reports.isNotEmpty()) write(kept(load() + reports))
        written.forEach(File::delete)
        // What a write a process death cut short left: the list's own, written under the lock, at
        // once, and a crash's once no thread can still be writing it.
        File(dir, "$LIST$TEMPORARY").delete()
        val stale = clock() - STALE_MS
        files.filter { it.name.startsWith(UNCAUGHT) && it.name.endsWith(TEMPORARY) && it.lastModified() < stale }
            .forEach(File::delete)
    }

    /** Keeps [reports] after those waiting; one already waiting is kept once. */
    fun add(reports: List<CrashReport>) = synchronized(lock) {
        if (reports.isNotEmpty()) write(kept(load() + reports))
    }

    /** The reports waiting, oldest first, none older than the backend's year. */
    fun pending(): List<CrashReport> = synchronized(lock) {
        val stored = load()
        val kept = kept(stored)
        if (kept.size != stored.size) write(kept)
        kept
    }

    /** Forgets the reports the backend took, or refused for good. */
    fun remove(ids: Set<String>) = synchronized(lock) {
        val stored = load()
        val kept = stored.filterNot { it.id in ids }
        if (kept.size != stored.size) write(kept)
    }

    /** Drops every report, waiting or written by the handler: at a sign-out. */
    fun clear() = synchronized(lock) {
        dir.listFiles().orEmpty().forEach(File::delete)
    }

    private fun kept(reports: List<CrashReport>): List<CrashReport> {
        val oldest = clock() - MAX_AGE_MS
        return reports.distinctBy { it.id }.filter { it.occurredAtMs >= oldest }.takeLast(KEPT)
    }

    private fun read(file: File): CrashReport? =
        runCatching { CrashReport.fromJson(JSONObject(file.readText())) }.getOrNull()

    private fun load(): List<CrashReport> {
        val text = runCatching { listFile.takeIf(File::isFile)?.readText() }.getOrNull() ?: return emptyList()
        val array = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
        return (0 until array.length()).mapNotNull { index -> array.optJSONObject(index)?.let(CrashReport::fromJson) }
    }

    private fun write(reports: List<CrashReport>) {
        if (reports.isEmpty()) {
            listFile.delete()
            return
        }
        if (!dir.isDirectory && !dir.mkdirs()) return
        val temporary = File(dir, "$LIST$TEMPORARY")
        temporary.writeText(JSONArray().apply { reports.forEach { put(it.toJson()) } }.toString())
        if (!temporary.renameTo(listFile)) temporary.delete()
    }

    companion object {
        /** One upload's worth, as iOS keeps; past it the oldest go. */
        const val KEPT = 20

        /** How old a crash's temporary file is before no write of it can still be under way. */
        private const val STALE_MS = 60_000L

        /** The backend drops a report older than a year, so it is not sent. */
        private const val MAX_AGE_MS = 365L * 24 * 60 * 60 * 1000

        private const val LIST = "pending.json"
        private const val UNCAUGHT = "uncaught-"
        private const val JSON = ".json"
        private const val TEMPORARY = ".tmp"
    }
}
