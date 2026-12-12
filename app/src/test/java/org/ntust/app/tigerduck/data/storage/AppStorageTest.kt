package org.ntust.app.tigerduck.data.storage

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.ntust.app.tigerduck.data.moodle.MoodleFileDownloads
import org.ntust.app.tigerduck.data.storage.AppStorage.Kind
import org.ntust.app.tigerduck.mail.model.MailBody
import org.ntust.app.tigerduck.mail.store.MailCache
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/**
 * Settings' Storage page: what each kind takes, as far as clearing it frees it, and clearing a
 * kind, or every downloaded one, without touching anything else the app or the user keeps.
 */
class AppStorageTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val files get() = File(temp.root, "files")
    private val cache get() = File(temp.root, "cache")
    private val moodleRoot get() = File(files, "moodle_files")
    private val moodleRecords get() = File(cache, "TigerDuckCache/moodle")
    private val mailRoot get() = File(cache, "mail")
    private val imagesRoot get() = File(cache, AppStorage.CLASS_TABLE_EXPORT_DIR)

    private fun write(file: File, bytes: Int): File {
        file.parentFile!!.mkdirs()
        file.writeBytes(ByteArray(bytes))
        return file
    }

    private val mailCache by lazy { MailCache(mailRoot) }

    /** The search index, measured and deleted by School Mail. */
    private var indexBytes = 7_000L
    private var indexClears = 0
    private var websiteClears = 0

    private fun storage(scope: kotlinx.coroutines.CoroutineScope, websiteData: AppStorage.Store? = null) = AppStorage(
        moodle = MoodleFileDownloads(root = { moodleRoot }, scope = scope, io = Dispatchers.Unconfined),
        moodleData = AppStorage.moodleDataStore({ moodleRecords }, { moodleRoot }, Dispatchers.Unconfined),
        mailAttachments = mailCache::withSettledAttachments,
        classTableImages = { imagesRoot },
        cachedMail = AppStorage.cachedMailStore(mailCache, Dispatchers.Unconfined),
        downloadedMail = AppStorage.downloadedMailStore(
            mailCache,
            indexBytes = { indexBytes },
            deleteIndex = { indexClears++; indexBytes = 0 },
            io = Dispatchers.Unconfined,
        ),
        websiteData = websiteData
            ?: AppStorage.websiteDataStore(File(temp.root, "data"), cache, Dispatchers.Unconfined) { websiteClears++ },
        io = Dispatchers.Unconfined,
    )

    /** Only the kinds the app downloaded. */
    private fun Map<Kind, Long>.downloads() = filterKeys { it.downloaded }

    // A member's picture opened in another app, beside the account's courses.
    private val openedPicture get() = File(moodleRoot, "a1b2/pictures/77-1")

    /** One of each downloaded kind, and the files around them that are not downloads. */
    private fun fill() {
        write(File(moodleRoot, "a1b2/1234/m/slot/0/Week 1.pdf"), 1_000)
        write(openedPicture, 200)
        write(File(moodleRecords, "B11/courses/1234/contents.json"), 300)
        write(File(mailRoot, "attachments/0b5e/Syllabus.pdf"), 3_000)
        write(File(imagesRoot, "4f1c/class table.png"), 500)
    }

    // A send stages a reply's attachments here while it goes out.
    private val staged get() = File(mailRoot, "attachments/outgoing-9d2e/1-Report.pdf")
    private val folderPage get() = File(mailRoot, "folders/inbox.json")
    private val browserDownload get() = File(temp.root, "Download/Handout.pdf")
    private val heldSend get() = File(temp.root, "no_backup/mail_held_sends/held.json")

    private fun saveBody() = mailCache.saveBody("INBOX", 1, 1, MailBody(null, "x".repeat(2_000), emptyList(), emptyMap()))

    @Test
    fun `each kind is measured on its own`() = runTest {
        fill()

        val sizes = storage(backgroundScope).measure()

        assertEquals(
            mapOf(Kind.MOODLE_FILES to 1_000L, Kind.MOODLE_DATA to 500L, Kind.MAIL_ATTACHMENTS to 3_000L, Kind.CLASS_TABLE_IMAGES to 500L),
            sizes.downloads(),
        )
    }

    @Test
    fun `deleting one kind leaves the others`() = runTest {
        fill()
        val storage = storage(backgroundScope)

        storage.clear(Kind.MOODLE_FILES)

        assertEquals(
            mapOf(Kind.MOODLE_FILES to 0L, Kind.MOODLE_DATA to 500L, Kind.MAIL_ATTACHMENTS to 3_000L, Kind.CLASS_TABLE_IMAGES to 500L),
            storage.measure().downloads(),
        )
        assertTrue("a member's picture is Moodle's data", openedPicture.exists())
    }

    @Test
    fun `Moodle's data is its records and member pictures, not the downloaded files`() = runTest {
        fill()
        val storage = storage(backgroundScope)

        storage.clear(Kind.MOODLE_DATA)

        assertEquals(0L, storage.measure()[Kind.MOODLE_DATA])
        assertFalse(openedPicture.exists())
        assertFalse(moodleRecords.exists())
        assertEquals(1_000L, storage.measure()[Kind.MOODLE_FILES])
    }

    @Test
    fun `mail attachments go, the cached mail and a send's staged files stay`() = runTest {
        fill()
        write(staged, 4_000)
        write(folderPage, 50)
        val storage = storage(backgroundScope)
        assertEquals(3_000L, storage.measure()[Kind.MAIL_ATTACHMENTS])

        storage.clear(Kind.MAIL_ATTACHMENTS)

        assertEquals(0L, storage.measure()[Kind.MAIL_ATTACHMENTS])
        assertTrue(staged.exists())
        assertTrue(folderPage.exists())
    }

    @Test
    fun `deleting every downloaded file takes those and nothing else`() = runTest {
        fill()
        write(staged, 4_000)
        write(folderPage, 50)
        write(browserDownload, 700)
        write(heldSend, 60)
        val storage = storage(backgroundScope)

        storage.clearDownloaded()

        assertEquals(Kind.entries.filter { it.downloaded }.associateWith { 0L }, storage.measure().downloads())
        assertTrue(staged.exists())
        assertTrue(folderPage.exists())
        assertTrue(browserDownload.exists())
        assertTrue(heldSend.exists())
    }

    @Test
    fun `an attachment opened a moment ago is counted, and goes`() = runTest {
        // As iOS's: what the row shows is what its delete frees.
        val opened = write(File(mailRoot, "attachments/77aa/Slides.pdf"), 2_000)
        val storage = storage(backgroundScope)
        assertEquals(2_000L, storage.measure()[Kind.MAIL_ATTACHMENTS])

        storage.clear(Kind.MAIL_ATTACHMENTS)

        assertFalse(opened.exists())
        assertEquals(0L, storage.measure()[Kind.MAIL_ATTACHMENTS])
    }

    @Test
    fun `an attachment still waiting to download stays, however long it waits`() = runTest {
        // Its file is open from the start, and the download may wait its turn for the mail session.
        val slot = mailCache.newAttachmentSlot()
        val waiting = write(File(slot, "Big.zip"), 10)
        val storage = storage(backgroundScope)

        storage.clear(Kind.MAIL_ATTACHMENTS)

        assertTrue(waiting.exists())
        mailCache.releaseAttachmentSlot(slot)
        storage.clear(Kind.MAIL_ATTACHMENTS)
        assertFalse(waiting.exists())
    }

    @Test
    fun `a class table image shared a moment ago is counted, and goes`() = runTest {
        val shared = write(File(imagesRoot, "9e2b/class table.png"), 800)
        val storage = storage(backgroundScope)
        assertEquals(800L, storage.measure()[Kind.CLASS_TABLE_IMAGES])

        storage.clear(Kind.CLASS_TABLE_IMAGES)

        assertFalse(shared.exists())
        assertEquals(0L, storage.measure()[Kind.CLASS_TABLE_IMAGES])
    }

    @Test
    fun `a link in a folder goes, not what it points to`() = runTest {
        write(heldSend, 60)
        imagesRoot.mkdirs()
        val link = File(imagesRoot, "4f1c")
        Files.createSymbolicLink(link.toPath(), heldSend.parentFile!!.toPath())
        val storage = storage(backgroundScope)
        assertEquals(0L, storage.measure()[Kind.CLASS_TABLE_IMAGES])

        storage.clear(Kind.CLASS_TABLE_IMAGES)

        assertFalse(Files.exists(link.toPath(), LinkOption.NOFOLLOW_LINKS))
        assertTrue(heldSend.exists())
    }

    @Test
    fun `deleting every downloaded file leaves the mail and the sites' data`() = runTest {
        fill()
        write(folderPage, 50)
        saveBody()
        val storage = storage(backgroundScope)

        storage.clearDownloaded()

        assertEquals(50L, storage.measure()[Kind.CACHED_MAIL])
        assertTrue(storage.measure()[Kind.DOWNLOADED_MAIL]!! > 7_000)
        assertEquals(0, indexClears)
        assertEquals(0, websiteClears)
    }

    @Test
    fun `the cache is the folder lists alone, and clearing it leaves the mails`() = runTest {
        fill()
        write(staged, 4_000)
        write(folderPage, 50)
        saveBody()
        val storage = storage(backgroundScope)
        assertEquals(50L, storage.measure()[Kind.CACHED_MAIL])

        storage.clear(Kind.CACHED_MAIL)

        assertEquals(0L, storage.measure()[Kind.CACHED_MAIL])
        assertFalse(folderPage.exists())
        assertTrue("a mail's body is the downloaded mail", mailCache.loadBody("INBOX", 1, 1) != null)
        assertEquals(3_000L, storage.measure()[Kind.MAIL_ATTACHMENTS])
        assertTrue(staged.exists())
    }

    @Test
    fun `the downloaded mail is the bodies and the search index, and both go`() = runTest {
        fill()
        write(folderPage, 50)
        saveBody()
        mailCache.saveSource("INBOX", 1, 1, "From: a@b\r\n\r\nHello")
        val storage = storage(backgroundScope)
        val downloaded = storage.measure()[Kind.DOWNLOADED_MAIL]!!
        assertTrue("the body is counted with the index", downloaded >= 7_000 + 2_000)
        assertEquals("not the lists or the attachments", mailCache.sizeBytes() - 50 - 3_000, downloaded - 7_000)

        storage.clear(Kind.DOWNLOADED_MAIL)

        assertEquals(0L, storage.measure()[Kind.DOWNLOADED_MAIL])
        assertEquals(1, indexClears)
        assertNull(mailCache.loadBody("INBOX", 1, 1))
        assertNull(mailCache.loadSource("INBOX", 1, 1))
        assertTrue(folderPage.exists())
        assertEquals(3_000L, storage.measure()[Kind.MAIL_ATTACHMENTS])
    }

    @Test
    fun `website data is what the browser's clearing empties, and the browser clears it`() = runTest {
        write(File(temp.root, "data/app_webview/Default/Cookies"), 300)
        write(File(temp.root, "data/app_webview/Default/Local Storage/leveldb/000003.log"), 1_000)
        write(File(cache, "WebView/Default/HTTP Cache/data_1"), 5_000)
        write(File(cache, "browser_uploads/photo.jpg"), 400)
        // Named profiles sit beside Default, as Chromium names them ("Profile <n>"): the links
        // browser's, and one a page opened at risk loaded in.
        write(File(temp.root, "data/app_webview/Profile 1/Cookies"), 200)
        write(File(cache, "WebView/Profile 1/HTTP Cache/Cache_Data/data_1"), 600)
        write(File(temp.root, "data/app_webview/Profile 2/Local Storage/leveldb/000003.log"), 150)
        // What no clearing of a site's data empties.
        write(File(temp.root, "data/app_webview/Default/GPUCache/data_0"), 800)
        write(File(temp.root, "data/app_webview/Profile 1/shared_proto_db/000003.log"), 50)
        write(File(temp.root, "data/app_webview/variations_seed"), 100)
        write(File(cache, "WebView/Crashpad/metadata"), 700)
        write(File(temp.root, "data/shared_prefs/tigerduck_prefs.xml"), 900)
        val storage = storage(backgroundScope)
        assertEquals(7_650L, storage.measure()[Kind.WEBSITE_DATA])

        storage.clear(Kind.WEBSITE_DATA)

        assertEquals(1, websiteClears)
    }

    @Test
    fun `a clearing is counted from when it is asked for until it is measured`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val storage = storage(backgroundScope, websiteData = AppStorage.Store(bytes = { 0L }, clear = { gate.await() }))
        assertEquals(0, storage.clearings.value)

        val clearing = backgroundScope.launch { storage.clear(Kind.WEBSITE_DATA) }
        testScheduler.runCurrent()
        assertEquals(1, storage.clearings.value)

        gate.complete(Unit)
        clearing.join()
        assertEquals(0, storage.clearings.value)
        assertEquals(0L, storage.sizes.value?.get(Kind.WEBSITE_DATA))
    }

    @Test
    fun `nothing downloaded yet measures as nothing`() = runTest {
        assertEquals(Kind.entries.filter { it.downloaded }.associateWith { 0L }, storage(backgroundScope).measure().downloads())
    }
}
