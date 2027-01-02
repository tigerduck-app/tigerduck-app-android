package org.ntust.app.tigerduck.mail.store

import org.ntust.app.tigerduck.mail.everyFile
import org.ntust.app.tigerduck.data.model.mail.SourceCacheDto
import org.ntust.app.tigerduck.data.model.mail.BodyCacheDto
import com.google.gson.JsonSerializer
import com.google.gson.GsonBuilder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.ntust.app.tigerduck.data.model.mail.MailAddressDto
import org.ntust.app.tigerduck.mail.imap.ResolvedFolders
import org.ntust.app.tigerduck.mail.imap.SpecialFolder
import org.ntust.app.tigerduck.mail.model.InlineImage
import org.ntust.app.tigerduck.mail.model.MailAddress
import org.ntust.app.tigerduck.mail.model.MailAttachment
import org.ntust.app.tigerduck.mail.model.MailBody
import org.ntust.app.tigerduck.mail.model.MailFlags
import org.ntust.app.tigerduck.mail.model.MailPage
import org.ntust.app.tigerduck.mail.model.MailSummary
import java.io.File
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class MailCacheTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun summary(uid: Long) = MailSummary(
        uid, MailAddress("教務處", "office@mail.ntust.edu.tw"), emptyList(), listOf(MailAddress(null, "me@x.tw")), emptyList(),
        "期中考", Instant.ofEpochMilli(1_000), null, MailFlags.NONE.copy(seen = true), 42, true, "<m$uid@x>", null, null,
    )

    private fun body(size: Int = 10) = MailBody(
        html = "<p>${"x".repeat(size)}</p>", plain = "x",
        attachments = listOf(MailAttachment("2", "報告.pdf", "application/pdf", 9, null)),
        inlineImages = mapOf("logo@x" to InlineImage("image/png", byteArrayOf(1, 2, 3))),
    )

    @Test
    fun `folder pages round trip under CJK folder names`() {
        val cache = MailCache(tmp.root)
        cache.saveFolder("寄件備份匣", MailPage(7, 3, listOf(summary(3), summary(2)), nextBeforeSeq = 1))
        val loaded = cache.loadFolder("寄件備份匣")!!
        assertEquals(7L, loaded.uidValidity)
        assertEquals(1, loaded.nextBeforeSeq)
        assertEquals(listOf(summary(3), summary(2)), loaded.messages!!.map { it.toModel() })
        assertNull(cache.loadFolder("INBOX"))
    }

    @Test
    fun `a folder page is dropped only under the validity it was saved under`() {
        val cache = MailCache(tmp.root)
        cache.saveFolder("INBOX", MailPage(2, 1, listOf(summary(1)), null))
        // Validity 1 is what the caller found obsolete; this page is already the new generation's.
        cache.deleteFolderUnder("INBOX", 1)
        assertEquals(2L, cache.loadFolder("INBOX")!!.uidValidity)
        cache.deleteFolderUnder("INBOX", 2)
        assertNull(cache.loadFolder("INBOX"))
        // Nothing cached is nothing to drop.
        cache.deleteFolderUnder("INBOX", 2)
        assertNull(cache.loadFolder("INBOX"))
    }

    @Test
    fun `bodies round trip and are keyed by uid validity`() {
        val cache = MailCache(tmp.root)
        cache.saveBody("INBOX", 5, 7, body())
        val loaded = cache.loadBody("INBOX", 5, 7)!!
        assertEquals("x", loaded.plain)
        assertEquals("報告.pdf", loaded.attachments.single().fileName)
        assertArrayEquals(byteArrayOf(1, 2, 3), loaded.inlineImages.getValue("logo@x").bytes)
        assertNull("a new UIDVALIDITY invalidates it", cache.loadBody("INBOX", 5, 8))
        assertNull(cache.loadBody("INBOX", 5, 7))
    }

    @Test
    fun `a sender kept only for its name survives the cache`() {
        val daemon = MailAddress("Mail Deliver System", "")
        val cache = MailCache(tmp.root)
        cache.saveFolder("INBOX", MailPage(1, 1, listOf(summary(1).copy(from = daemon)), nextBeforeSeq = null))
        val from = cache.loadFolder("INBOX")!!.messages!!.single().toModel().from
        assertEquals("reloading from cache must not turn the sender back into '(no sender)'", daemon, from)
        assertFalse(from!!.isRoutable)
        // An entry with neither a name nor an address is still worth nothing and is dropped.
        assertNull(MailAddressDto(null, null).toModel())
        assertNull(MailAddressDto("  ", " ").toModel())
    }

    @Test
    fun `a bounce's null reverse-path survives the cache, and pages written without it read back null`() {
        val cache = MailCache(tmp.root)
        cache.saveFolder("INBOX", MailPage(1, 1, listOf(summary(1).copy(returnPath = "<>")), nextBeforeSeq = null))
        assertEquals("<>", cache.loadFolder("INBOX")!!.messages!!.single().toModel().returnPath)
        // A page cached before the field existed simply has no such key: Gson leaves it null, and
        // the mail is then judged exactly as it was before.
        cache.saveFolder("INBOX", MailPage(1, 1, listOf(summary(1)), nextBeforeSeq = null))
        assertNull(cache.loadFolder("INBOX")!!.messages!!.single().toModel().returnPath)
    }

    @Test
    fun `wrong versions and corrupt files are deleted, never thrown`() {
        val cache = MailCache(tmp.root)
        cache.saveFolder("INBOX", MailPage(1, 0, emptyList(), null))
        val file = File(tmp.root, "folders").listFiles()!!.single()
        file.writeText("{ not json")
        assertNull(cache.loadFolder("INBOX"))
        assertFalse(file.exists())

        cache.saveFolder("INBOX", MailPage(1, 0, emptyList(), null))
        val again = File(tmp.root, "folders").listFiles()!!.single()
        again.writeText(again.readText().replace("\"version\":${MailCache.VERSION}", "\"version\":999"))
        assertNull(cache.loadFolder("INBOX"))
        assertFalse(again.exists())
    }

    @Test
    fun `the body cache evicts least recently used files past its limit`() {
        val cache = MailCache(tmp.root, maxBodyBytes = 3_000)
        cache.saveBody("INBOX", 1, 7, body(1_000))
        File(tmp.root, "bodies").listFiles()!!.forEach { it.setLastModified(1_000) }
        cache.saveBody("INBOX", 2, 7, body(1_000))
        cache.saveBody("INBOX", 3, 7, body(1_000))
        assertNull("oldest evicted", cache.loadBody("INBOX", 1, 7))
        assertTrue(cache.loadBody("INBOX", 3, 7) != null)
    }

    @Test
    fun `sources round trip, are keyed by uid validity and never collide with a body`() {
        val cache = MailCache(tmp.root)
        cache.saveBody("INBOX", 5, 7, body())
        cache.saveSource("INBOX", 5, 7, "Subject: x\r\n\r\nraw")
        assertEquals("Subject: x\r\n\r\nraw", cache.loadSource("INBOX", 5, 7))
        assertEquals("the source must not have overwritten the body", "x", cache.loadBody("INBOX", 5, 7)!!.plain)
        assertNull("a new UIDVALIDITY invalidates it", cache.loadSource("INBOX", 5, 8))
        assertNull(cache.loadSource("INBOX", 5, 7))
        assertNull(cache.loadSource("INBOX", 6, 7))
    }

    @Test
    fun `sources share the bodies' LRU budget instead of growing beside it`() {
        val cache = MailCache(tmp.root, maxBodyBytes = 3_000)
        cache.saveBody("INBOX", 1, 7, body(1_000))
        File(tmp.root, "bodies").listFiles()!!.forEach { it.setLastModified(1_000) }
        cache.saveSource("INBOX", 2, 7, "s".repeat(1_000))
        cache.saveSource("INBOX", 3, 7, "s".repeat(1_000))
        assertNull("the oldest entry is evicted, body or source alike", cache.loadBody("INBOX", 1, 7))
        assertTrue(cache.loadSource("INBOX", 3, 7) != null)
    }

    @Test
    fun `an oversized source is not cached and leaves existing bodies intact`() {
        val cache = MailCache(tmp.root, maxBodyBytes = 4_000)
        cache.saveBody("INBOX", 1, 7, body(200))
        // Bigger than half the 4,000-byte budget: caching it would evict almost everything
        // else just to fit this one entry, so it must never be written at all.
        cache.saveSource("INBOX", 2, 7, "s".repeat(5_000))
        assertNull("an entry over half the shared budget must not be cached", cache.loadSource("INBOX", 2, 7))
        assertTrue(
            "the existing body must survive an oversized source that was never written",
            cache.loadBody("INBOX", 1, 7) != null,
        )
        assertEquals(
            "nothing should have been written or evicted",
            1,
            File(tmp.root, "bodies").listFiles()!!.size,
        )
    }

    @Test
    fun `a normal-sized source is still cached and readable`() {
        val cache = MailCache(tmp.root, maxBodyBytes = 4_000)
        cache.saveSource("INBOX", 1, 7, "Subject: x\r\n\r\nraw source body")
        assertEquals("Subject: x\r\n\r\nraw source body", cache.loadSource("INBOX", 1, 7))
    }

    @Test
    fun `an oversized body is not cached and leaves other cached entries intact`() {
        val cache = MailCache(tmp.root, maxBodyBytes = 4_000)
        cache.saveSource("INBOX", 1, 7, "small source")
        // saveBody shares the exact same exposure as saveSource: a huge body (e.g. large
        // inline images) must be rejected the same way, not just the source path.
        cache.saveBody("INBOX", 2, 7, body(5_000))
        assertNull("a body over half the shared budget must not be cached", cache.loadBody("INBOX", 2, 7))
        assertEquals("small source", cache.loadSource("INBOX", 1, 7))
    }

    @Test
    fun `sizeBytes counts folders, bodies, sources and attachments together`() {
        val cache = MailCache(tmp.root)
        assertEquals(0L, cache.sizeBytes())
        cache.saveFolder("INBOX", MailPage(1, 1, listOf(summary(1)), null))
        cache.saveBody("INBOX", 1, 1, body())
        cache.saveSource("INBOX", 1, 1, "raw")
        cache.attachmentsDir.mkdirs()
        File(cache.attachmentsDir, "a.pdf").writeText("0123456789")
        val expected = tmp.root.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        assertEquals(expected, cache.sizeBytes())
        assertTrue(cache.sizeBytes() > 10)
    }

    @Test
    fun `clearAll removes everything including attachments`() {
        val cache = MailCache(tmp.root)
        cache.saveBody("INBOX", 1, 7, body())
        cache.attachmentsDir.mkdirs()
        File(cache.attachmentsDir, "a.pdf").writeText("x")
        cache.clearAll()
        assertFalse(tmp.root.exists() && tmp.root.listFiles()!!.isNotEmpty())
    }

    @Test
    fun `a write that fails (read-only cache directory) never throws`() {
        val cache = MailCache(tmp.root)
        val foldersDir = File(tmp.root, "folders")
        foldersDir.mkdirs()
        foldersDir.setWritable(false)
        try {
            cache.saveFolder("INBOX", MailPage(1, 0, emptyList(), null))
            assertNull("the failed write must leave no readable cache entry", cache.loadFolder("INBOX"))
        } finally {
            foldersDir.setWritable(true)
        }
    }

    /**
     * A sign-out's clear that lands after the check said the account was still signed in waits
     * for the save it allowed, and then removes it: the departing student's body is never left in
     * the emptied cache (tigerduck-app/tigerduck-app-android#294).
     */
    @Test
    fun `a clear that races a save allowed a moment earlier still leaves nothing`() {
        val cache = MailCache(tmp.root)
        val cleared = CountDownLatch(1)
        var clearing: Thread? = null

        val saved = cache.saveBodyIf("INBOX", 1, 7, body()) {
            clearing = thread { cache.clearAll(); cleared.countDown() }
            // Given the time to finish first if it could; held behind the save, it cannot.
            cleared.await(300, TimeUnit.MILLISECONDS)
            true
        }
        clearing!!.join(5_000)

        assertTrue(saved)
        assertNull(cache.loadBody("INBOX", 1, 7))
    }

    @Test
    fun `a body is saved only while still current`() {
        val cache = MailCache(tmp.root)
        assertFalse(cache.saveBodyIf("INBOX", 1, 7, body()) { false })
        assertNull(cache.loadBody("INBOX", 1, 7))
        assertTrue(cache.saveBodyIf("INBOX", 2, 7, body()) { true })
        assertTrue(cache.loadBody("INBOX", 2, 7) != null)
    }

    @Test
    fun `a tapped image prunes the files over a day old, as a download does, but never one in use`() {
        val cache = MailCache(tmp.root)
        val twoDaysAgo = System.currentTimeMillis() - 2 * 24 * 60 * 60 * 1000L
        val old = File(cache.attachmentsDir, "old").apply { mkdirs(); File(this, "a.png").writeBytes(byteArrayOf(1)); setLastModified(twoDaysAgo) }
        val writing = cache.newAttachmentSlot().apply { setLastModified(twoDaysAgo) }
        val fresh = File(cache.attachmentsDir, "fresh").apply { mkdirs() }

        val saved = cache.saveAttachmentIf("image.png", byteArrayOf(2)) { true }

        assertFalse(old.exists())
        assertTrue(writing.exists())
        assertTrue(fresh.exists())
        assertArrayEquals(byteArrayOf(2), saved!!.readBytes())
    }

    @Test
    fun `a download that starts while Storage clears the attachments keeps its folder`() {
        val cache = MailCache(File(tmp.root, "mail"))
        val opened = File(cache.attachmentsDir, "0b5e").apply { mkdirs() }
        val staging = File(cache.attachmentsDir, "${MailCache.OUTGOING_PREFIX}9d2e").apply { mkdirs() }
        val listing = CountDownLatch(1)
        var started: File? = null
        var download: Thread? = null

        cache.withSettledAttachments { folders ->
            assertEquals(listOf(opened), folders)
            // A download asks for its folder while the clearing has its list.
            download = thread { listing.countDown(); started = cache.newAttachmentSlot() }
            assertTrue(listing.await(5, TimeUnit.SECONDS))
            download.join(200)
            assertTrue("waits for the clearing", download.isAlive)
            folders.forEach { it.deleteRecursively() }
        }
        download!!.join(5_000)

        assertTrue(started!!.exists())
        assertTrue(staging.exists())
        assertFalse(opened.exists())
        cache.withSettledAttachments { assertEquals(emptyList<File>(), it) }
    }

    private val folders = ResolvedFolders(
        mapOf(SpecialFolder.INBOX to "INBOX", SpecialFolder.SENT to "寄件備份匣", SpecialFolder.TRASH to "回收筒"),
        listOf("Moodle 課程討論區", "專題"),
    )

    @Test
    fun `the folder list is kept for the account whose LIST resolved it, and for nobody else`() {
        val cache = MailCache(tmp.root)
        assertNull(cache.loadFolderList("b10000001@mail.ntust.edu.tw"))
        assertTrue(cache.saveFolderListIf("B10000001@mail.ntust.edu.tw", folders) { true })
        assertEquals(folders, cache.loadFolderList("b10000001@mail.ntust.edu.tw"))
        assertNull(cache.loadFolderList("b10000002@mail.ntust.edu.tw"))
        // Not saved for an account that has left; what was kept stays as it was.
        assertFalse(cache.saveFolderListIf("b10000002@mail.ntust.edu.tw", ResolvedFolders(emptyMap(), emptyList())) { false })
        assertEquals(folders, cache.loadFolderList("b10000001@mail.ntust.edu.tw"))
        // One account's list replaces another's.
        assertTrue(cache.saveFolderListIf("b10000002@mail.ntust.edu.tw", folders) { true })
        assertNull(cache.loadFolderList("b10000001@mail.ntust.edu.tw"))

        cache.clearAll()
        assertNull(cache.loadFolderList("b10000002@mail.ntust.edu.tw"))
    }

    @Test
    fun `a folder list that cannot be read is none, and what a newer build wrote is read as far as this one knows`() {
        val cache = MailCache(tmp.root)
        cache.saveFolderListIf("me@x.tw", folders) { true }
        val file = tmp.root.listFiles()!!.single { it.isFile }
        file.writeText("{ not json")
        assertNull(cache.loadFolderList("me@x.tw"))
        assertFalse(file.exists())

        // No owner (a file from before owners were written, or damaged): nobody's.
        file.writeText("""{"version":${MailCache.VERSION},"special":{"INBOX":"INBOX"},"others":[]}""")
        assertNull(cache.loadFolderList("me@x.tw"))

        // A role this build does not know and a null name are left out, not thrown on.
        file.writeText(
            """{"version":${MailCache.VERSION},"owner":"me@x.tw","special":{"INBOX":"INBOX","ARCHIVE":"封存","SENT":null},"others":["專題",null]}""",
        )
        assertEquals(ResolvedFolders(mapOf(SpecialFolder.INBOX to "INBOX"), listOf("專題")), cache.loadFolderList("me@x.tw"))

        // Fields missing altogether: no folders at all, which no LIST resolves, so none.
        file.writeText("""{"version":${MailCache.VERSION},"owner":"me@x.tw"}""")
        assertNull(cache.loadFolderList("me@x.tw"))

        file.writeText("""{"version":999,"owner":"me@x.tw","special":{},"others":[]}""")
        assertNull(cache.loadFolderList("me@x.tw"))
        assertFalse(file.exists())
    }

    @Test
    fun `a folder list naming a folder twice is none`() {
        val cache = MailCache(tmp.root)
        cache.saveFolderListIf("me@x.tw", folders) { true }
        val file = tmp.root.listFiles()!!.single { it.isFile }
        // A role's folder among the others too: All mail would read its page twice.
        file.writeText("""{"version":${MailCache.VERSION},"owner":"me@x.tw","special":{"INBOX":"INBOX","SENT":"寄件備份匣"},"others":["寄件備份匣"]}""")
        assertNull(cache.loadFolderList("me@x.tw"))
        file.writeText("""{"version":${MailCache.VERSION},"owner":"me@x.tw","special":{"INBOX":"INBOX"},"others":["專題","專題"]}""")
        assertNull(cache.loadFolderList("me@x.tw"))
        file.writeText("""{"version":${MailCache.VERSION},"owner":"me@x.tw","special":{"INBOX":"INBOX","TRASH":"INBOX"},"others":[]}""")
        assertNull(cache.loadFolderList("me@x.tw"))
    }

    @Test
    fun `the cached lists Storage counts and clears include the folder list`() {
        val cache = MailCache(tmp.root)
        cache.saveFolder("INBOX", MailPage(1, 0, emptyList(), null))
        val pages = cache.listsBytes()
        cache.saveFolderListIf("me@x.tw", folders) { true }
        assertTrue(cache.listsBytes() > pages)

        cache.clearLists()

        assertEquals(0L, cache.listsBytes())
        assertNull(cache.loadFolderList("me@x.tw"))
    }

    /** [body] as the 4.2.0 release wrote it, with no part or name for a picture. */
    private val writtenBy420 = """{"version":1,"uidValidity":7,"uid":5,"html":"\u003cimg src\u003d\"cid:logo@x\"\u003e","plain":"x",""" +
        """"attachments":[{"partId":"2","fileName":"a.pdf","contentType":"application/pdf","sizeBytes":9}],""" +
        """"inlineImages":[{"contentId":"logo@x","contentType":"image/png","base64":"AQID"}]}"""

    @Test
    fun `a body the release before kept still loads, its picture reached by its Content-ID`() {
        val cache = MailCache(tmp.root)
        cache.saveBody("INBOX", 5, 7, body())
        File(tmp.root, "bodies").listFiles()!!.single().writeText(writtenBy420)
        val loaded = cache.loadBody("INBOX", 5, 7)!!
        assertEquals("""<img src="cid:logo@x">""", loaded.html)
        assertArrayEquals(byteArrayOf(1, 2, 3), loaded.inlineImages.getValue("logo@x").bytes)
        assertEquals(listOf("2" to "a.pdf", "cid:logo@x" to "image.png"), loaded.everyFile().map { it.partId to it.fileName })
    }

    @Test
    fun `a picture's part and name survive the cache`() {
        val cache = MailCache(tmp.root)
        cache.saveBody("INBOX", 5, 7, body().copy(inlineImages = mapOf("a" to InlineImage("image/png", byteArrayOf(1), "1.2", "logo.png"))))
        assertEquals("1.2" to "logo.png", cache.loadBody("INBOX", 5, 7)!!.everyFile().last().run { partId to fileName })
    }

    @Test
    fun `a body or source over the ceiling is never made into JSON`() {
        val refusing = GsonBuilder()
            .registerTypeAdapter(BodyCacheDto::class.java, JsonSerializer<BodyCacheDto> { _, _, _ -> error("made into JSON") })
            .registerTypeAdapter(SourceCacheDto::class.java, JsonSerializer<SourceCacheDto> { _, _, _ -> error("made into JSON") })
            .create()
        val cache = MailCache(tmp.root, refusing, maxBodyBytes = 2_000)
        cache.saveBody("INBOX", 5, 7, body().copy(inlineImages = mapOf("a" to InlineImage("image/png", ByteArray(800)))))
        cache.saveBody("INBOX", 5, 7, body().copy(plain = "中".repeat(400)))
        cache.saveSource("INBOX", 5, 7, "x".repeat(1_001))
        assertNull(cache.loadBody("INBOX", 5, 7))
    }

    private val scansDir by lazy { File(tmp.root, "scanner") }
    private val scans by lazy { MailCache(File(tmp.root, "mail"), scansDir = scansDir) }

    private fun scan() = File(scansDir, "1.pdf").apply { parentFile!!.mkdirs(); writeText("scan") }

    @Test
    fun `a scan is kept while a composer waits for one, and the scanner its folder`() {
        val (one, other) = Any() to Any()
        scans.awaitScan(one)
        scans.awaitScan(other)
        val left = scan()
        scans.scanEnded(one)
        scans.sweepScans()
        assertTrue(left.exists())
        scans.scanEnded(other)
        scans.sweepScans()
        assertFalse(left.exists())
        assertTrue(scansDir.exists())
    }

    @Test
    fun `the clear of an account that leaves takes its scans, and waits for none after it`() {
        scans.awaitScan(Any())
        val left = scan()
        scans.clearAll()
        assertFalse(left.exists())
        val late = scan()
        scans.sweepScans()
        assertFalse(late.exists())
    }

    @Test
    fun `a scan is moved to its place, or is gone`() {
        val place = File(scans.newAttachmentSlot(), "Scan document.pdf")
        val refused = scan()
        assertNull("its account has left", scans.takeScanIf(refused, place) { false })
        assertFalse(refused.exists())
        assertNull("it is not there", scans.takeScanIf(File(scansDir, "2.pdf"), place) { true })
        assertEquals(place, scans.takeScanIf(scan(), place) { true })
        assertEquals("scan", place.readText())

        scans.clearAll()
        val late = scan()
        assertNull("its folder went with its account", scans.takeScanIf(late, place) { true })
        assertFalse(late.exists())
    }

    @Test
    fun `a folder is found again in the next process, until a sign-out`() {
        val folder = scans.newAttachmentSlot()
        val next = MailCache(File(tmp.root, "mail"), scansDir = scansDir)
        assertEquals(folder, next.attachmentSlot(folder.name))
        assertEquals(setOf(folder.name), next.attachmentSlotsInUse())
        next.clearAll()
        assertNull(MailCache(File(tmp.root, "mail")).attachmentSlot(folder.name))
    }

    @Test
    fun `a build without a scanner has no scans to clear`() {
        val cache = MailCache(File(tmp.root, "mail"))
        cache.sweepScans()
        cache.clearAll()
        assertEquals(emptyList<File>(), tmp.root.listFiles()!!.toList())
    }
}
