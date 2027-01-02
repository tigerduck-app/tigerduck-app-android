package org.ntust.app.tigerduck.mail.store

import com.google.gson.Gson
import org.ntust.app.tigerduck.data.model.mail.BodyCacheDto
import org.ntust.app.tigerduck.data.model.mail.FolderCacheDto
import org.ntust.app.tigerduck.data.model.mail.FolderListCacheDto
import org.ntust.app.tigerduck.data.model.mail.SourceCacheDto
import org.ntust.app.tigerduck.mail.imap.ResolvedFolders
import org.ntust.app.tigerduck.mail.model.MailBody
import org.ntust.app.tigerduck.mail.model.MailPage
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID

/**
 * Versioned JSON files under cacheDir/mail (spec §8.1). The server is the
 * source of truth: anything unreadable is deleted and fetched again.
 */
class MailCache(
    private val root: File,
    private val gson: Gson = Gson(),
    private val maxBodyBytes: Long = 20L * 1024 * 1024,
    /** Where the document scanner leaves the PDF of a scan, a folder of its own in the app's cache; null in a build without one. */
    private val scansDir: File? = null,
) {
    private val foldersDir get() = File(root, "folders")
    private val bodiesDir get() = File(root, "bodies")
    private val folderListFile get() = File(root, "folder_list.json")
    val attachmentsDir: File get() = File(root, "attachments")

    /**
     * A single body or source larger than this is not cached at all. Bodies and sources share
     * one [maxBodyBytes] LRU budget (see [saveSource]); an entry anywhere near the full budget
     * is nearly as bad as one over it, since caching it evicts almost everything else just to
     * make room for one item. Capping any single entry at half the budget guarantees caching
     * one thing can never evict more than half of what's already there, so the cache always
     * keeps more than just whatever was written most recently.
     */
    private val maxEntryBytes = maxBodyBytes / 2

    @Synchronized
    fun loadFolder(folder: String): FolderCacheDto? {
        val file = File(foldersDir, key(folder))
        val dto = read(file, FolderCacheDto::class.java) ?: return null
        if (dto.version != VERSION) {
            file.delete(); return null
        }
        return dto
    }

    @Synchronized
    fun saveFolder(folder: String, page: MailPage) {
        write(
            File(foldersDir, key(folder)),
            FolderCacheDto(VERSION, page.uidValidity, page.totalMessages, page.nextBeforeSeq ?: 0, page.messages.map { it.toDto() }),
        )
    }

    /**
     * [saveFolder] while [stillCurrent] says the page is still the signed-in account's, asked
     * under the lock [clearAll] takes, and says whether it saved. As [saveBodyIf]: a sign-out
     * moves its account before it clears the cache, so a page it allows lands before that clear
     * and goes with it, and a page that lands after it is not kept for whoever signs in next.
     */
    @Synchronized
    fun saveFolderIf(folder: String, page: MailPage, stillCurrent: () -> Boolean): Boolean {
        if (!stillCurrent()) return false
        saveFolder(folder, page)
        return true
    }

    /**
     * The folders [owner]'s last LIST resolved ([saveFolderListIf]): null when none is kept, when
     * the one kept is another account's, or when it cannot be read or names no folder at all.
     */
    @Synchronized
    fun loadFolderList(owner: String): ResolvedFolders? {
        val dto = read(folderListFile, FolderListCacheDto::class.java) ?: return null
        if (dto.version != VERSION) {
            folderListFile.delete(); return null
        }
        return dto.takeIf { it.owner == owner.lowercase() }?.toModel()?.takeIf { it.special.isNotEmpty() || it.others.isNotEmpty() }
    }

    /**
     * Keeps [folders] as [owner]'s, the account whose LIST resolved them, in place of any kept
     * before, while [stillCurrent] says that is still the signed-in account: asked under the lock
     * [clearAll] takes, as [saveFolderIf] asks. Says whether it kept them.
     */
    @Synchronized
    fun saveFolderListIf(owner: String, folders: ResolvedFolders, stillCurrent: () -> Boolean): Boolean {
        if (!stillCurrent()) return false
        write(folderListFile, folders.toDto(VERSION, owner.lowercase()))
        return true
    }

    /** Drops [folder]'s cached page, e.g. once its UIDVALIDITY no longer matches the server's. */
    @Synchronized
    fun deleteFolder(folder: String) {
        File(foldersDir, key(folder)).delete()
    }

    /**
     * Drops [folder]'s cached page only while it is still the one read under [uidValidity]. A
     * caller that found that generation gone on the server must not take with it a page the
     * current generation has written since -- the only offline copy of the new mailbox there is.
     * Read, compared and deleted under the one lock, so a save in between is never the page that goes.
     */
    @Synchronized
    fun deleteFolderUnder(folder: String, uidValidity: Long) {
        val file = File(foldersDir, key(folder))
        val dto = read(file, FolderCacheDto::class.java) ?: return
        if (dto.uidValidity == uidValidity) file.delete()
    }

    @Synchronized
    fun loadBody(folder: String, uid: Long, uidValidity: Long): MailBody? {
        val file = File(bodiesDir, key(bodyKey(folder, uid)))
        val dto = read(file, BodyCacheDto::class.java) ?: return null
        if (dto.version != VERSION || dto.uidValidity != uidValidity || dto.uid != uid) {
            file.delete(); return null
        }
        file.setLastModified(System.currentTimeMillis())
        return dto.toModel()
    }

    /** The UIDVALIDITY [folder]'s mail [uid] has its body kept under: the version it was read in. Null with none kept. */
    @Synchronized
    fun bodyValidity(folder: String, uid: Long): Long? =
        read(File(bodiesDir, key(bodyKey(folder, uid))), BodyCacheDto::class.java)?.takeIf { it.version == VERSION && it.uid == uid }?.uidValidity

    @Synchronized
    fun saveBody(folder: String, uid: Long, uidValidity: Long, body: MailBody) {
        saveBounded(File(bodiesDir, key(bodyKey(folder, uid))), body.leastJsonBytes()) { body.toDto(uidValidity, uid) }
    }

    /**
     * [saveBody] while [stillCurrent] says the body is still the signed-in account's, asked under
     * the lock [clearAll] takes, and says whether it saved. A sign-out moves its account before it
     * clears the cache, so a body it allows lands before that clear and goes with it.
     */
    @Synchronized
    fun saveBodyIf(folder: String, uid: Long, uidValidity: Long, body: MailBody, stillCurrent: () -> Boolean): Boolean {
        if (!stillCurrent()) return false
        saveBody(folder, uid, uidValidity, body)
        return true
    }

    /**
     * The raw source, keyed and invalidated exactly like a body and kept in the same directory,
     * so one [maxBodyBytes] budget and one LRU sweep cover bodies and sources together. Its key
     * carries a suffix a body key can never produce, so the two never collide on one file.
     */
    @Synchronized
    fun loadSource(folder: String, uid: Long, uidValidity: Long): String? {
        val file = File(bodiesDir, key(sourceKey(folder, uid)))
        val dto = read(file, SourceCacheDto::class.java) ?: return null
        val source = dto.source
        if (dto.version != VERSION || dto.uidValidity != uidValidity || dto.uid != uid || source == null) {
            file.delete(); return null
        }
        file.setLastModified(System.currentTimeMillis())
        return source
    }

    @Synchronized
    fun saveSource(folder: String, uid: Long, uidValidity: Long, source: String) {
        saveBounded(File(bodiesDir, key(sourceKey(folder, uid))), leastJsonBytes(source)) { SourceCacheDto(VERSION, uidValidity, uid, source) }
    }

    /** [saveSource] while [stillCurrent] says the source is still the signed-in account's, as [saveBodyIf] asks. */
    @Synchronized
    fun saveSourceIf(folder: String, uid: Long, uidValidity: Long, source: String, stillCurrent: () -> Boolean): Boolean {
        if (!stillCurrent()) return false
        saveSource(folder, uid, uidValidity, source)
        return true
    }

    /**
     * Every byte under the cache root — folders, bodies, sources and downloaded attachments
     * alike, since that is what actually occupies the disk. Walking the tree is real IO, so
     * callers keep it off the main thread.
     */
    @Synchronized
    fun sizeBytes(): Long = root.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    @Synchronized
    fun clearAll() {
        root.deleteRecursively()
        // None is waited for any more: one that comes back to a composer of theirs now is turned down.
        scansAwaited.clear()
        sweepScans()
    }

    /** The cached folder pages and the folder list: what [clearLists] deletes. As iOS's `MailCache.Part.lists`. */
    @Synchronized
    fun listsBytes(): Long = foldersDir.walkTopDown().filter { it.isFile }.sumOf { it.length() } + folderListFile.length()

    /** Deletes the cached folder pages and the folder list, which fetch again as the list opens. Nothing else goes. */
    @Synchronized
    fun clearLists() {
        foldersDir.deleteRecursively()
        folderListFile.delete()
    }

    /**
     * The mails' bodies and sources: with the search index, what Settings' Storage page calls the
     * downloaded mail, as iOS's `MailCache.Part.messages`. [clearBodies] deletes them.
     */
    @Synchronized
    fun bodiesBytes(): Long = bodiesDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    /** Deletes the bodies and sources; the attachments and the files a send is staging stay. */
    @Synchronized
    fun clearBodies() {
        bodiesDir.deleteRecursively()
    }

    /** The [attachmentsDir] folders an attachment is still being written into, by name. */
    private val slotsInUse = HashSet<String>()

    /**
     * A new folder under [attachmentsDir] for one attachment, in use until [releaseAttachmentSlot]:
     * Settings' "Downloaded files" leaves it alone however long its download waits for the mail
     * session, since the download holds its file open the whole time.
     */
    @Synchronized
    fun newAttachmentSlot(): File =
        File(attachmentsDir, UUID.randomUUID().toString()).also {
            it.mkdirs()
            slotsInUse += it.name
        }

    /** The folder [newAttachmentSlot] named [name] before the system ended the app, in use again; null once it is gone, as after a sign-out. */
    @Synchronized
    fun attachmentSlot(name: String): File? = File(attachmentsDir, name).takeIf { it.isDirectory }?.also { slotsInUse += name }

    @Synchronized
    fun releaseAttachmentSlot(slot: File) {
        slotsInUse -= slot.name
    }

    @Synchronized
    fun attachmentSlotsInUse(): Set<String> = slotsInUse.toSet()

    /**
     * Runs [block] on the [attachmentsDir] folders Settings' Storage counts and clears: not one a
     * download is still writing into, nor one a send is staging. Under the lock [newAttachmentSlot]
     * takes, so a download that starts meanwhile makes its folder after [block] is done, and no
     * folder is listed before it is marked in use.
     */
    @Synchronized
    fun withSettledAttachments(block: (List<File>) -> Unit) {
        block(attachmentsDir.listFiles().orEmpty().filterNot { it.name in slotsInUse || it.name.startsWith(OUTGOING_PREFIX) })
    }

    /** Deletes each [attachmentsDir] folder over a day old that no download is still writing into. */
    @Synchronized
    fun pruneAttachments() {
        val cutoff = System.currentTimeMillis() - DAY_MS
        attachmentsDir.listFiles()?.filter { it.lastModified() < cutoff && it.name !in slotsInUse }?.forEach { it.deleteRecursively() }
    }

    /**
     * [bytes] as [name] in a new folder under [attachmentsDir], while [stillCurrent] says they are
     * still the signed-in account's, asked under the lock [clearAll] takes, as [saveBodyIf] asks:
     * a sign-out's clear waits for the write it allowed, then takes it. Null when not written.
     * Prunes first, as a download does.
     */
    @Synchronized
    fun saveAttachmentIf(name: String, bytes: ByteArray, stillCurrent: () -> Boolean): File? {
        if (!stillCurrent()) return null
        pruneAttachments()
        val slot = File(attachmentsDir, UUID.randomUUID().toString())
        return try {
            slot.mkdirs()
            File(slot, name).apply { writeBytes(bytes) }
        } catch (e: IOException) {
            slot.deleteRecursively()
            null
        }
    }

    /** Who a scan in [scansDir] may still be for: each composer the scanner was opened from, until it has the scan. */
    private val scansAwaited = mutableSetOf<Any>()

    /** The scanner opens for [by]: [sweepScans] leaves [scansDir] alone until [scanEnded]. */
    @Synchronized
    fun awaitScan(by: Any) {
        scansAwaited += by
    }

    @Synchronized
    fun scanEnded(by: Any) {
        scansAwaited -= by
    }

    /** Deletes the scans nobody took, unless one is still waited for. Not [scansDir] itself, which is the scanner's. */
    @Synchronized
    fun sweepScans() {
        if (scansAwaited.isEmpty()) scansDir?.listFiles()?.forEach { it.deleteRecursively() }
    }

    /**
     * [scan], as the scanner left it, moved to [place], while [stillCurrent] says it is still the
     * signed-in account's, asked as [saveAttachmentIf] asks. Null when it is not, or the file or
     * [place]'s folder is not there. Either way [scan] is gone after.
     */
    @Synchronized
    fun takeScanIf(scan: File, place: File?, stillCurrent: () -> Boolean): File? {
        if (place != null && stillCurrent() && scan.renameTo(place)) return place
        scan.delete()
        return null
    }

    private fun <T> read(file: File, type: Class<T>): T? {
        if (!file.exists()) return null
        return try {
            gson.fromJson(file.readText(), type)
        } catch (_: Exception) {
            file.delete()
            null
        }
    }

    private fun write(file: File, value: Any) {
        writeText(file, gson.toJson(value))
    }

    /**
     * The bodies/sources write path: an entry over [maxEntryBytes] is skipped outright rather
     * than written and then cleaned up by [evictBodies] — checking the size up front means an
     * oversized entry never touches disk and never disturbs the LRU order of what's already
     * cached (see [maxEntryBytes]). One that takes [leastBytes] at least is not even made into
     * JSON when that alone is over: a mail full of photos is several copies of them on the way.
     */
    private fun saveBounded(file: File, leastBytes: Long, value: () -> Any) {
        if (leastBytes > maxEntryBytes) return
        val json = gson.toJson(value())
        if (json.toByteArray(Charsets.UTF_8).size > maxEntryBytes) return
        writeText(file, json)
        evictBodies()
    }

    private fun writeText(file: File, json: String) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        try {
            tmp.writeText(json)
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        } catch (_: java.io.IOException) {
            tmp.delete()
        }
    }

    private fun evictBodies() {
        val files = bodiesDir.listFiles()?.filter { it.isFile && it.name.endsWith(".json") }?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        for (file in files) {
            if (total <= maxBodyBytes) break
            total -= file.length()
            file.delete()
        }
    }

    private fun bodyKey(folder: String, uid: Long) = "$folder\u0000$uid"

    private fun sourceKey(folder: String, uid: Long) = "$folder\u0000$uid\u0000source"

    private fun key(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) } + ".json"

    companion object {
        const val VERSION = 1

        /** How a send's staging folder under [attachmentsDir] is named. */
        const val OUTGOING_PREFIX = "outgoing-"

        private const val DAY_MS = 24L * 60 * 60 * 1000
    }
}
