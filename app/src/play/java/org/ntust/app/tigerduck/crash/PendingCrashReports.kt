package org.ntust.app.tigerduck.crash

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicInteger

/**
 * The crash reports kept on the phone until the backend takes or refuses them, in their own folder
 * (`noBackupFilesDir/crash_reports/`): at most [KEPT] in all, the list and the handler's files
 * together, as iOS's `pendingCrashReports`, and none older than the backend's year, which it would
 * drop. A sign-out drops them all ([clear]): the launches that made them were the departing account's.
 *
 * The uncaught handler writes each crash to a file of its own as the process dies ([writeUncaught]),
 * without the lock, and the next launch takes those files up into the list ([takeUpUncaught]).
 * Everything else runs under one lock, so a sign-out's [clear] is never undone by a write that
 * read the list before it.
 *
 * The bound: the handler writes only while the list's size, which every write of the list keeps
 * beside it ([COUNT]) for the handler to read without the lock, its files on disk and its writes
 * under way stay within [KEPT]; once that many wait, a new Java crash is not recorded. Every
 * write of the list leaves room for the handler's files on disk, the oldest dropped first. Only
 * two writes racing, a crash on one thread as the list is written on another, can leave one over
 * [KEPT] on disk, until the next write of the list or the next launch's take-up. A process death
 * between the list's two writes can leave the count ahead of the list, which would hold the handler
 * back with room to spare; the next launch's take-up counts the list again.
 */
internal class PendingCrashReports(private val dir: File, private val clock: () -> Long) {

    private val lock = Any()
    private val listFile get() = File(dir, LIST)
    private val countFile get() = File(dir, COUNT)

    // The handler's writes under way in this process, which no file on disk shows yet.
    private val writing = AtomicInteger()

    /**
     * Writes [report] for the next launch, synchronously and alone, as the process is about to die:
     * to a temporary file, synced, then renamed, so a launch never reads half of one. Not past
     * [KEPT] files, so a crash at every start cannot fill the disk. Throws when it cannot write.
     */
    fun writeUncaught(report: CrashReport) {
        if (!dir.isDirectory && !dir.mkdirs()) error("no folder for crash reports")
        val underWay = writing.incrementAndGet()
        try {
            if (listedCount() + uncaughtOnDisk() + underWay > KEPT) return
            val name = "$UNCAUGHT${report.id}$JSON"
            val temporary = File(dir, "$name$TEMPORARY")
            FileOutputStream(temporary).use { out ->
                out.write(report.toJson().toString().toByteArray())
                out.fd.sync()
            }
            if (!temporary.renameTo(File(dir, name))) temporary.delete()
        } finally {
            writing.decrementAndGet()
        }
    }

    /**
     * Takes the crashes the handler wrote into the list, oldest first, and deletes their files.
     * A handler's temporary file is deleted only once it is [STALE_MS] old: a crash on another
     * thread may be writing it now, as in a crash loop at launch, and takes no lock to wait on.
     */
    fun takeUpUncaught(keeps: (CrashReport) -> Boolean = { true }) = synchronized(lock) {
        val files = dir.listFiles().orEmpty()
        val written = files.filter { it.name.startsWith(UNCAUGHT) && it.name.endsWith(JSON) }
        val reports = written.mapNotNull(::read).filter(keeps).sortedWith(compareBy({ it.occurredAtMs }, { it.id }))
        // Room for what the handler writes meanwhile, as the files taken up are deleted.
        if (reports.isNotEmpty()) write(kept(load() + reports, KEPT - (uncaughtOnDisk() - written.size))) else recount()
        written.forEach(File::delete)
        // What a write a process death cut short left: the list's own, written under the lock, at
        // once, and a crash's once no thread can still be writing it.
        File(dir, "$LIST$TEMPORARY").delete()
        File(dir, "$COUNT$TEMPORARY").delete()
        val stale = clock() - STALE_MS
        files.filter { it.name.startsWith(UNCAUGHT) && it.name.endsWith(TEMPORARY) && it.lastModified() < stale }
            .forEach(File::delete)
    }

    /**
     * Keeps those of [reports] that [keeps] takes, asked under the lock a sign-out clears under,
     * after those waiting; one already waiting is kept once.
     */
    fun add(reports: List<CrashReport>, keeps: (CrashReport) -> Boolean = { true }) = synchronized(lock) {
        val taken = reports.filter(keeps)
        if (taken.isNotEmpty()) write(kept(load() + taken, KEPT - uncaughtOnDisk()))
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

    /** [reports] once each, none past the backend's year, the newest [room] of them. */
    private fun kept(reports: List<CrashReport>, room: Int = KEPT): List<CrashReport> {
        val oldest = clock() - MAX_AGE_MS
        return reports.distinctBy { it.id }.filter { it.occurredAtMs >= oldest }.takeLast(room.coerceIn(0, KEPT))
    }

    /** The list's size as its last write left it, read without the lock; none with no list. */
    private fun listedCount(): Int = runCatching { countFile.readText().trim().toInt() }.getOrDefault(0)

    /** Sets the count beside the list to the list's own size, where a write cut short left it ahead. */
    private fun recount() {
        val listed = load().size
        if (listedCount() == listed) return
        if (listed == 0) countFile.delete() else replace(countFile, listed.toString())
    }

    private fun uncaughtOnDisk(): Int = dir.list()?.count { it.startsWith(UNCAUGHT) && it.endsWith(JSON) } ?: 0

    private fun read(file: File): CrashReport? =
        runCatching { CrashReport.fromJson(JSONObject(file.readText())) }.getOrNull()

    private fun load(): List<CrashReport> {
        val text = runCatching { listFile.takeIf(File::isFile)?.readText() }.getOrNull() ?: return emptyList()
        val array = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
        return (0 until array.length()).mapNotNull { index -> array.optJSONObject(index)?.let(CrashReport::fromJson) }
    }

    /** The list, and its size beside it for the handler: the larger of old and new until both are written. */
    private fun write(reports: List<CrashReport>) {
        if (reports.isEmpty()) {
            listFile.delete()
            countFile.delete()
            return
        }
        if (!dir.isDirectory && !dir.mkdirs()) return
        // A list growing is counted before it is written, and one shrinking after.
        if (reports.size > listedCount()) replace(countFile, reports.size.toString())
        replace(listFile, JSONArray().apply { reports.forEach { put(it.toJson()) } }.toString())
        replace(countFile, reports.size.toString())
    }

    private fun replace(file: File, text: String) {
        val temporary = File(dir, "${file.name}$TEMPORARY")
        temporary.writeText(text)
        if (!temporary.renameTo(file)) temporary.delete()
    }

    companion object {
        /** One upload's worth, as iOS keeps; past it the oldest go. */
        const val KEPT = 20

        /** How old a crash's temporary file is before no write of it can still be under way. */
        private const val STALE_MS = 60_000L

        /** The backend drops a report older than a year, so it is not sent. */
        private const val MAX_AGE_MS = 365L * 24 * 60 * 60 * 1000

        private const val LIST = "pending.json"

        /** The list's size, beside it, for the handler. */
        private const val COUNT = "pending.count"
        private const val UNCAUGHT = "uncaught-"
        private const val JSON = ".json"
        private const val TEMPORARY = ".tmp"
    }
}
