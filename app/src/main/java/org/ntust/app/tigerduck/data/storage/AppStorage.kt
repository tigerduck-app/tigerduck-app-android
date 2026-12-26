package org.ntust.app.tigerduck.data.storage

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.browser.AndroidWebViewStorage
import org.ntust.app.tigerduck.browser.BrowserDataCleaner
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.moodle.MoodleFileDownloads
import org.ntust.app.tigerduck.mail.SchoolMailRepository
import org.ntust.app.tigerduck.mail.store.MailCache
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What the app keeps on the phone that can be cleared, for Settings' Storage page: what each
 * [Kind] takes, and clearing it, in iOS's kinds (`StorageKind`). Four are files the app downloaded
 * or keeps for Moodle, where only it can see them ([Kind.downloaded]); three are what School Mail
 * and the TigerDuck browser keep: the cached mail lists, the mail downloaded for reading and
 * search, and the sites' data. Nothing else the app keeps goes with them: not a mail waiting to
 * send, not the files a send is staging, not the app's own data. The TigerDuck browser saves its
 * downloads to the phone's Downloads folder, where they are the user's, so they are not counted.
 *
 * Each kind measures what clearing it deletes, no more and no less, so a kind cleared measures 0,
 * but for the empty stores the WebView keeps.
 * An attachment still downloading stays, as iOS's; nothing else is kept back for its age. Nothing
 * here follows a link out of the folders it measures and deletes.
 *
 * [sizes] is shared by every page that shows them, and [refresh], [clear] and
 * [clearDownloaded] take turns: a clearing outlives the page it started on, and the page open
 * when it ends shows it. [clearings] says while one is asked for and not done.
 */
@Singleton
class AppStorage internal constructor(
    private val moodle: MoodleFileDownloads,
    private val moodleData: Store,
    /** Runs its block on the mail attachments' folders, under the mail cache's lock ([MailCache.withSettledAttachments]). */
    private val mailAttachments: ((List<File>) -> Unit) -> Unit,
    private val classTableImages: () -> File,
    private val cachedMail: Store,
    private val downloadedMail: Store,
    private val websiteData: Store,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    @Inject
    constructor(
        moodle: MoodleFileDownloads,
        dataCache: DataCache,
        mailCache: MailCache,
        mail: SchoolMailRepository,
        browser: BrowserDataCleaner,
        @ApplicationContext context: Context,
    ) : this(
        moodle = moodle,
        moodleData = moodleDataStore({ dataCache.moodleDir }, dataCache::moodleDownloadsRoot, Dispatchers.IO),
        mailAttachments = mailCache::withSettledAttachments,
        classTableImages = { File(context.cacheDir, CLASS_TABLE_EXPORT_DIR) },
        cachedMail = cachedMailStore(mailCache, Dispatchers.IO),
        downloadedMail = downloadedMailStore(mailCache, mail::searchIndexBytes, mail::deleteSearchIndex, Dispatchers.IO),
        websiteData = websiteDataStore(context.dataDir, context.cacheDir, Dispatchers.IO, clear = browser::clearWebsiteData),
    )

    /** Something kept as a whole, measured and cleared through its owner. */
    class Store(val bytes: suspend () -> Long, val clear: suspend () -> Unit)

    enum class Kind(val downloaded: Boolean) {
        /** Moodle's materials and attachments ([MoodleFileDownloads]), not the member pictures. */
        MOODLE_FILES(downloaded = true),

        /** Moodle's records kept for each account, and its member pictures. As iOS's `moodleData`. */
        MOODLE_DATA(downloaded = true),

        /** Attachments opened from School Mail, each in a folder of its own. */
        MAIL_ATTACHMENTS(downloaded = true),

        /** Class table images made for sharing, each in a folder of its own. */
        CLASS_TABLE_IMAGES(downloaded = true),

        /** School Mail's cached folder pages, which it fetches again as a folder opens. */
        CACHED_MAIL(downloaded = false),

        /** The mails School Mail downloaded, their bodies and the search index: slow to fetch again. */
        DOWNLOADED_MAIL(downloaded = false),

        /** What sites keep in the TigerDuck browser: cookies, their storage, the pages' cache. */
        WEBSITE_DATA(downloaded = false),
    }

    private val _sizes = MutableStateFlow<Map<Kind, Long>?>(null)

    /** The last [refresh]'s sizes, or the sizes after the last clearing; null until the first. */
    val sizes: StateFlow<Map<Kind, Long>?> = _sizes.asStateFlow()

    private val _clearings = MutableStateFlow(0)

    /** How many clearings are asked for and not yet measured after; the page waits while any is. */
    val clearings: StateFlow<Int> = _clearings.asStateFlow()

    private val busy = Mutex()

    suspend fun refresh() {
        busy.withLock { _sizes.value = measure() }
    }

    /** The bytes each kind takes, as far as clearing it would free them. Real IO: off the main thread. */
    suspend fun measure(): Map<Kind, Long> {
        val moodleBytes = moodle.measure()
        val files = withContext(io) {
            mapOf(
                Kind.MOODLE_FILES to moodleBytes,
                Kind.MAIL_ATTACHMENTS to attachmentsBytes(),
                Kind.CLASS_TABLE_IMAGES to entries(classTableImages()).sumOf(::bytes),
            )
        }
        return files + mapOf(
            Kind.MOODLE_DATA to moodleData.bytes(),
            Kind.CACHED_MAIL to cachedMail.bytes(),
            Kind.DOWNLOADED_MAIL to downloadedMail.bytes(),
            Kind.WEBSITE_DATA to websiteData.bytes(),
        )
    }

    /**
     * Clears [kind], then measures. Moodle's downloads on their way stop first, as a sign-out
     * stops them; each file downloads again when it is next opened.
     */
    suspend fun clear(kind: Kind) = clearing { remove(kind) }

    /** Clears every kind the app downloaded ([Kind.downloaded]), not the mail or the sites' data. */
    suspend fun clearDownloaded() = clearing { Kind.entries.filter { it.downloaded }.forEach { remove(it) } }

    /** Counted in [clearings] from the moment it is asked for, so a page shows it waiting its turn. */
    private suspend fun clearing(removing: suspend () -> Unit) {
        _clearings.update { it + 1 }
        try {
            busy.withLock {
                removing()
                _sizes.value = measure()
            }
        } finally {
            _clearings.update { it - 1 }
        }
    }

    private suspend fun remove(kind: Kind) {
        when (kind) {
            Kind.MOODLE_FILES -> moodle.clearFiles()
            Kind.MOODLE_DATA -> moodleData.clear()
            Kind.MAIL_ATTACHMENTS -> withContext(io) { mailAttachments { it.forEach(::delete) } }
            Kind.CLASS_TABLE_IMAGES -> withContext(io) { entries(classTableImages()).forEach(::delete) }
            Kind.CACHED_MAIL -> cachedMail.clear()
            Kind.DOWNLOADED_MAIL -> downloadedMail.clear()
            Kind.WEBSITE_DATA -> websiteData.clear()
        }
    }

    /**
     * What the attachments' folders take, but not one a download is still writing into, however
     * long it has waited, nor one a send is staging, which it still has to read.
     */
    private fun attachmentsBytes(): Long {
        var total = 0L
        mailAttachments { folders -> total = folders.sumOf(::bytes) }
        return total
    }

    companion object {
        /** Under cacheDir, where the class table export writes its images. */
        const val CLASS_TABLE_EXPORT_DIR = "class_table_export"

        /** School Mail's cached folder pages and folder list ([MailCache.listsBytes]). As iOS's `mailCache`. */
        internal fun cachedMailStore(cache: MailCache, io: CoroutineDispatcher): Store = Store(
            bytes = { withContext(io) { cache.listsBytes() } },
            clear = { withContext(io) { cache.clearLists() } },
        )

        /**
         * The mail School Mail downloaded: the bodies and sources [cache] keeps, and the search
         * index, measured and deleted by its owner, which stops the download first. As iOS's `mail`.
         */
        internal fun downloadedMailStore(
            cache: MailCache,
            indexBytes: suspend () -> Long,
            deleteIndex: suspend () -> Unit,
            io: CoroutineDispatcher,
        ): Store = Store(
            bytes = { indexBytes() + withContext(io) { cache.bodiesBytes() } },
            clear = {
                deleteIndex()
                withContext(io) { cache.clearBodies() }
            },
        )

        /**
         * Moodle's data: every account's records under [records], and the member pictures each
         * account's downloads keep beside its files ([MoodleFileDownloads.PICTURES_DIR]). Each is
         * fetched again as its page opens. As iOS's `MoodleUserData`.
         */
        internal fun moodleDataStore(records: () -> File, downloads: () -> File, io: CoroutineDispatcher): Store {
            fun folders() = listOf(records()) +
                entries(downloads()).map { File(it, MoodleFileDownloads.PICTURES_DIR) }
            return Store(
                bytes = { withContext(io) { folders().sumOf(::bytes) } },
                clear = { withContext(io) { folders().forEach(::delete) } },
            )
        }

        /**
         * What the app's WebViews keep of the sites, which [clear], the browser's own
         * ([BrowserDataCleaner.clearWebsiteData]), empties: under their profiles in [dataDir] and
         * their cache in [cacheDir], at the top or in a profile (Default, or one made by name), the
         * folders and files of [SITE_DATA], and the photos taken for a page's upload field. Not the
         * rest of the WebView's folders (its GPU cache, crash reports, settings), which no clearing
         * of a site's data empties: a clearing that is done leaves the empty stores the WebView makes
         * again, some tens of kilobytes for each profile used (its empty cookie database, for one).
         */
        internal fun websiteDataStore(dataDir: File, cacheDir: File, io: CoroutineDispatcher, clear: suspend () -> Unit): Store = Store(
            bytes = { withContext(io) { siteData(dataDir, cacheDir).sumOf(::bytes) } },
            clear = clear,
        )

        /**
         * At the top of the WebView's folders, in its Default profile, and in each named profile
         * (the links browser's, and those pages opened at risk loaded in), which the clearing
         * empties or deletes.
         */
        private fun siteData(dataDir: File, cacheDir: File): List<File> =
            listOf(File(dataDir, WEBVIEW_PROFILE_DIR), File(cacheDir, WEBVIEW_CACHE_DIR))
                .flatMap { listOf(it) + profiles(it) }
                .flatMap { dir -> SITE_DATA.map { File(dir, it) } } +
                File(cacheDir, AndroidWebViewStorage.UPLOADS_DIR)

        /** The profiles' folders right under [webView]: the Default profile's, and each made by name. */
        private fun profiles(webView: File): List<File> =
            entries(webView).filter { it.name == WEBVIEW_DEFAULT_PROFILE || WEBVIEW_NAMED_PROFILE.matches(it.name) }

        /** Where a WebView keeps its profiles under the app's data folder, and their cache under the cache folder. */
        private const val WEBVIEW_PROFILE_DIR = "app_webview"
        private const val WEBVIEW_CACHE_DIR = "WebView"
        private const val WEBVIEW_DEFAULT_PROFILE = "Default"

        /**
         * The folder of a profile made by name ([androidx.webkit.ProfileStore]), beside Default's in
         * both: Chromium numbers them as it makes them, "Profile 1", "Profile 2" and on
         * (android_webview's AwBrowserContextStore), whatever the profile's name.
         */
        private val WEBVIEW_NAMED_PROFILE = Regex("Profile [0-9]+")

        /**
         * The names Chromium gives what a site keeps, which the WebView's clearing deletes: cookies,
         * web and session storage, IndexedDB, Web SQL, service workers with Cache Storage, the
         * file system API, and the HTTP and code caches.
         */
        private val SITE_DATA = listOf(
            "Cookies", "Cookies-journal", "Local Storage", "Session Storage", "IndexedDB", "databases",
            "Service Worker", "File System", "HTTP Cache", "Code Cache",
        )

        /** The entries right under [dir], none when it is missing. */
        private fun entries(dir: File): List<File> = dir.listFiles().orEmpty().toList()

        /** Walks [entry] without following links: a link is an entry of its own, not what it points to. */
        private fun walk(entry: File, visit: (Path, BasicFileAttributes) -> Unit, leave: (Path) -> Unit = {}) {
            if (!Files.exists(entry.toPath(), LinkOption.NOFOLLOW_LINKS)) return
            Files.walkFileTree(entry.toPath(), object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    visit(file, attrs)
                    return FileVisitResult.CONTINUE
                }

                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    visit(dir, attrs)
                    return FileVisitResult.CONTINUE
                }

                override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                    leave(dir)
                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult = FileVisitResult.CONTINUE
            })
        }

        private fun bytes(entry: File): Long {
            var total = 0L
            walk(entry, { _, attrs -> if (attrs.isRegularFile) total += attrs.size() })
            return total
        }

        /** Deletes [entry], files and links alike, and each folder once it is empty. */
        private fun delete(entry: File) {
            walk(
                entry,
                visit = { path, attrs -> if (!attrs.isDirectory) { val _ = runCatching { Files.delete(path) } } },
                leave = { dir -> val _ = runCatching { Files.delete(dir) } },
            )
        }
    }
}
