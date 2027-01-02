package org.ntust.app.tigerduck.files.rar

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.ntust.app.tigerduck.files.ArchiveFormat
import org.ntust.app.tigerduck.files.ArchiveItem
import org.ntust.app.tigerduck.files.ArchiveLimits
import org.ntust.app.tigerduck.files.ArchiveListing
import org.ntust.app.tigerduck.files.ArchiveProblem
import org.ntust.app.tigerduck.files.ArchiveProblemException
import org.ntust.app.tigerduck.files.Archives
import java.io.DataOutputStream
import java.io.File
import java.io.InterruptedIOException
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.random.Random

/**
 * A RAR archive as the file viewer reads it: what the process that decodes it says, taken for no
 * more than the archive's own word, and that process ended whatever it does.
 */
class RarArchivesTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun list(processes: RarProcesses?, limits: ArchiveLimits = ArchiveLimits(), head: ByteArray = rar5()): ArchiveListing =
        Archives.list(rarSource(processes, head), limits)

    private fun extract(
        processes: RarProcesses,
        item: ArchiveItem,
        limits: ArchiveLimits = ArchiveLimits(),
        size: Long = 1_000,
        into: File = temp.newFolder(),
    ): File = Archives.extract(rarSource(processes, size = size), item, into, limits)

    private fun problem(block: () -> Any): ArchiveProblem = try {
        block()
        throw AssertionError("nothing was wrong")
    } catch (e: ArchiveProblemException) {
        e.problem
    }

    private fun item(path: String, index: Int = 0, size: Long? = 4) =
        ArchiveItem(index, path, size, modified = null, isDirectory = false, problem = null)

    @Test
    fun `a rar lists its files and folders with their sizes and dates, old format and new`() {
        for (head in listOf(rar5(), rar4())) {
            val processes = FakeRarProcesses.holding(
                rarFile("labs/week 1.txt", "fake".toByteArray()),
                rarFile("labs", size = 0, kind = RarEntryKind.FOLDER),
                rarFile("課程大綱.pdf", ByteArray(10), modified = null),
            )

            val listing = list(processes, head = head)

            assertEquals(ArchiveFormat.RAR, listing.format)
            assertEquals(
                listOf(
                    ArchiveItem(0, "labs/week 1.txt", 4, 1_700_000_000_000L, isDirectory = false, problem = null),
                    ArchiveItem(1, "labs", null, 1_700_000_000_000L, isDirectory = true, problem = null),
                    ArchiveItem(2, "課程大綱.pdf", 10, null, isDirectory = false, problem = null),
                ),
                listing.items,
            )
            assertFalse(listing.truncated)
        }
    }

    @Test
    fun `a file is taken out under a name of the app's, whatever path it claims`() {
        val bytes = Random(1).nextBytes(200_000)
        val processes = FakeRarProcesses.holding(rarFile("a.txt"), rarFile("../../../shared_prefs/x.xml", bytes))
        val folder = temp.newFolder()

        val item = list(processes).items[1]
        val taken = extract(processes, item, size = 200_000, into = folder)

        assertEquals("../../../shared_prefs/x.xml", item.path)
        assertEquals(File(folder, "item-1.xml"), taken)
        assertArrayEquals(bytes, taken.readBytes())
        assertEquals(listOf(taken), folder.listFiles().orEmpty().toList())
    }

    @Test
    fun `names follow the other formats' rules, in the encodings a zip's are read in`() {
        fun raw(bytes: ByteArray) = FakeRarEntry(RarEntry(bytes, RarEntryKind.FILE, encrypted = false, 1, null))
        val processes = FakeRarProcesses.holding(
            rarFile("/etc/passwd"),
            rarFile("C:\\Users\\.\\me\\\\notes.txt"),
            rarFile("./"),
            rarFile("bell\u0007.txt"),
            raw("課程.txt".toByteArray(charset("x-windows-950"))),
            raw("課程.txt".toByteArray()),
        )

        val items = list(processes).items

        // The unnamed one is counted, so the files after it are still found by their place.
        assertEquals(listOf(0, 1, 3, 4, 5), items.map { it.index })
        assertEquals(listOf("etc/passwd", "C:/Users/me/notes.txt", "bell\u0007.txt", "課程.txt", "課程.txt"), items.map { it.path })
    }

    @Test
    fun `a name longer than any archive has is damage, and never held`() {
        val processes = FakeRarProcesses { _, answer ->
            val data = DataOutputStream(answer)
            data.writeByte(1)
            data.writeInt(Int.MAX_VALUE)
            data.flush()
            hang()
        }

        assertEquals(ArchiveProblem.BROKEN, problem { list(processes) })
        assertEquals(ArchiveProblem.BROKEN, problem { list(FakeRarProcesses.holding(rarFile("n".repeat(70_000)))) })
    }

    @Test
    fun `sizes and dates no file has aren't shown`() {
        val processes = FakeRarProcesses.holding(
            rarFile("negative", size = -5, modified = -1),
            rarFile("far", size = null, modified = Long.MAX_VALUE),
            rarFile("zero", size = Long.MAX_VALUE, modified = 0),
        )

        val items = list(processes).items

        assertEquals(listOf(null, null, Long.MAX_VALUE), items.map { it.size })
        assertEquals(listOf(null, null, null), items.map { it.modified })
    }

    @Test
    fun `encrypted files, links and other things that are no file say so, and aren't asked for`() {
        val processes = FakeRarProcesses.holding(
            rarFile("secret.txt", encrypted = true),
            rarFile("shortcut", kind = RarEntryKind.LINK),
            rarFile("pipe", kind = RarEntryKind.OTHER),
            rarFile("private", kind = RarEntryKind.FOLDER, encrypted = true),
        )

        val items = list(processes).items

        assertEquals(listOf(ArchiveProblem.PASSWORD, ArchiveProblem.LINK, ArchiveProblem.UNSUPPORTED, null), items.map { it.problem })
        assertEquals(ArchiveProblem.PASSWORD, problem { extract(processes, items[0]) })
        assertEquals(1, processes.started.size)
    }

    @Test
    fun `a file said to be fine that turns out encrypted or a link isn't taken out`() {
        assertEquals(ArchiveProblem.PASSWORD, problem { extract(FakeRarProcesses.holding(rarFile("a.txt", encrypted = true)), item("a.txt")) })
        assertEquals(ArchiveProblem.LINK, problem { extract(FakeRarProcesses.holding(rarFile("a.txt", kind = RarEntryKind.LINK)), item("a.txt")) })
        assertEquals(ArchiveProblem.UNSUPPORTED, problem { extract(FakeRarProcesses.holding(rarFile("a.txt", kind = RarEntryKind.FOLDER)), item("a.txt")) })
        // Nor one in the place of the file that was tapped.
        assertEquals(ArchiveProblem.BROKEN, problem { extract(FakeRarProcesses.holding(rarFile("b.txt")), item("a.txt")) })
        assertEquals(ArchiveProblem.BROKEN, problem { extract(FakeRarProcesses.holding(rarFile("a.txt")), item("a.txt", index = 3)) })
    }

    @Test
    fun `the list stops at its limit and says so, with no more of the archive read`() {
        val processes = FakeRarProcesses { _, answer ->
            val writer = RarFrames.Writer(answer)
            var index = 0
            while (true) writer.entry(rarFile("file ${index++}.txt").entry)
        }

        val listing = list(processes, ArchiveLimits(maxItems = 10))

        assertEquals(10, listing.items.size)
        assertTrue(listing.truncated)
        assertTrue(processes.started.single().awaitEnd())
    }

    @Test
    fun `a rar with nothing in it lists nothing`() {
        assertEquals(emptyList<ArchiveItem>(), list(FakeRarProcesses.holding()).items)
    }

    @Test
    fun `a file larger than it says, or than it may be, isn't taken out`() {
        val lying = FakeRarProcesses.holding(rarFile("a.bin", ByteArray(5_000), size = 4))
        val folder = temp.newFolder()

        assertEquals(ArchiveProblem.BROKEN, problem { extract(lying, item("a.bin"), into = folder) })
        assertEquals(ArchiveProblem.TOO_LARGE, problem { extract(lying, item("a.bin"), ArchiveLimits(maxEntryBytes = 4_000)) })
        // A bomb: far more than its packed size.
        assertEquals(
            ArchiveProblem.TOO_LARGE,
            problem { extract(FakeRarProcesses.holding(rarFile("a.bin", ByteArray(5_000))), item("a.bin"), ArchiveLimits(ratioFreeBytes = 100), size = 10) },
        )
        assertEquals(0, folder.listFiles().orEmpty().size)
    }

    @Test
    fun `a file smaller than it says is damaged, and one that says no size isn't`() {
        assertEquals(ArchiveProblem.BROKEN, problem { extract(FakeRarProcesses.holding(rarFile("a.bin", size = 400)), item("a.bin")) })
        assertEquals("fake", extract(FakeRarProcesses.holding(rarFile("a.bin", size = null)), item("a.bin")).readText())
    }

    @Test
    fun `every pass has a process of its own, ended once it is over`() {
        val processes = FakeRarProcesses.holding(rarFile("a.txt"))

        val item = list(processes).items.single()
        assertTrue(processes.started.single().ended)
        extract(processes, item)
        extract(processes, item)

        assertEquals(3, processes.started.size)
        assertTrue(processes.started.all { it.ended })
    }

    @Test(timeout = 20_000)
    fun `a process that reads nothing more and says nothing is ended, and the archive is damaged`() {
        val looping = FakeRarProcesses { _, answer ->
            RarFrames.Writer(answer).entry(rarFile("a.txt").entry)
            hang()
        }

        assertEquals(ArchiveProblem.BROKEN, problem { list(looping, ArchiveLimits(stallMillis = 300)) })
        assertEquals(ArchiveProblem.BROKEN, problem { extract(looping, item("a.txt"), ArchiveLimits(stallMillis = 300)) })
        assertTrue(looping.started.all { it.ended })
    }

    @Test(timeout = 20_000)
    fun `one that won't end holds nothing up`() {
        val processes = FakeRarProcesses { _, _ -> survivesItsEnd = true; hang() }

        assertEquals(ArchiveProblem.BROKEN, problem { list(processes, ArchiveLimits(stallMillis = 300)) })
    }

    @Test(timeout = 20_000)
    fun `one still reading the archive is left to, until the pass takes too long`() {
        fun slow(millis: Long) = FakeRarProcesses { entry, answer ->
            val until = System.currentTimeMillis() + millis
            while (System.currentTimeMillis() < until) {
                readTo++
                Thread.sleep(20)
            }
            RarServing.answer({ FakeRarReader(listOf(rarFile("a.txt"))) }, entry, answer)
        }

        assertEquals("fake", extract(slow(millis = 1_500), item("a.txt"), ArchiveLimits(stallMillis = 500)).readText())
        // Too slow to read, as any other archive is.
        assertEquals(ArchiveProblem.TOO_LARGE, problem { list(slow(millis = 10_000), ArchiveLimits(stallMillis = 500, timeLimitMillis = 1_000)) })
    }

    @Test(timeout = 20_000)
    fun `leaving the page ends the process at once`() {
        val processes = FakeRarProcesses { _, _ -> hang() }
        val thrown = AtomicReference<Throwable>()
        val interrupted = AtomicReference<Boolean>()

        val caller = thread {
            try {
                list(processes)
            } catch (e: Throwable) {
                thrown.set(e)
                interrupted.set(Thread.currentThread().isInterrupted)
            }
        }
        while (processes.started.isEmpty() || caller.state != Thread.State.TIMED_WAITING) Thread.sleep(5)
        caller.interrupt()
        caller.join(5_000)

        assertTrue(thrown.get().toString(), thrown.get() is InterruptedIOException)
        // Still marked, which is how the page tells a stop from a damaged archive.
        assertEquals(true, interrupted.get())
        assertTrue(processes.started.single().ended)
    }

    @Test(timeout = 20_000)
    fun `a process that dies is an archive that can't be read, with nothing left of the file`() {
        val silent = FakeRarProcesses { _, _ -> }
        val halfway = FakeRarProcesses { _, answer ->
            val writer = RarFrames.Writer(answer)
            writer.entry(rarFile("a.txt", ByteArray(10)).entry)
            writer.bytes(ByteArray(4), 4)
        }
        val folder = temp.newFolder()

        assertEquals(ArchiveProblem.BROKEN, problem { list(silent) })
        assertEquals(ArchiveProblem.BROKEN, problem { list(halfway) })
        assertEquals(ArchiveProblem.BROKEN, problem { extract(halfway, item("a.txt"), into = folder) })
        assertEquals(0, folder.listFiles().orEmpty().size)
    }

    @Test(timeout = 20_000)
    fun `an answer that is none is a damaged archive`() {
        val answers = listOf(
            byteArrayOf(99), // no such frame
            byteArrayOf(2, -1, -1, -1, -1), // bytes, minus one of them
            byteArrayOf(2, 127, 0, 0, 0), // or two billion
            byteArrayOf(4, 120, 0, 0), // a problem there is none of
        )
        for (answer in answers) {
            val processes = FakeRarProcesses { _, out -> out.write(answer); out.flush(); hang() }
            assertEquals(answer.contentToString(), ArchiveProblem.BROKEN, problem { list(processes) })
        }
        // A file's bytes where its name should be, and the other way around.
        val bytesFirst = FakeRarProcesses { _, out -> RarFrames.Writer(out).bytes(ByteArray(4), 4); hang() }
        assertEquals(ArchiveProblem.BROKEN, problem { list(bytesFirst) })
        assertEquals(ArchiveProblem.BROKEN, problem { extract(bytesFirst, item("a.txt")) })
        val twoNames = FakeRarProcesses { _, out -> repeat(2) { RarFrames.Writer(out).entry(rarFile("a.txt").entry) }; hang() }
        assertEquals(ArchiveProblem.BROKEN, problem { extract(twoNames, item("a.txt")) })
    }

    @Test
    fun `what the process says is wrong is what the page says`() {
        for (said in ArchiveProblem.entries) {
            val processes = FakeRarProcesses { _, answer -> RarFrames.Writer(answer).problem(said, "RAR solid archive support\u0000 unavailable.\u202E" + "x".repeat(900)) }
            try {
                list(processes)
                fail("$said")
            } catch (e: ArchiveProblemException) {
                assertEquals(said, e.problem)
                // Its words are kept for the page's details, and only plain, short ones.
                val words = e.cause?.message.orEmpty()
                assertTrue(words, words.startsWith("RAR solid archive support unavailable."))
                assertTrue(words, words.length <= 200)
            }
        }
    }

    @Test
    fun `a volume of several, or one with its names encrypted, says so without being read`() {
        val processes = FakeRarProcesses.holding(rarFile("a.txt"))

        assertEquals(ArchiveProblem.UNSUPPORTED, problem { list(processes, head = rar5(flags = 0x01)) })
        assertEquals(ArchiveProblem.UNSUPPORTED, problem { list(processes, head = rar5(flags = 0x03, extra = true)) })
        assertEquals(ArchiveProblem.UNSUPPORTED, problem { list(processes, head = rar4(flags = 0x0111)) })
        assertEquals(ArchiveProblem.PASSWORD, problem { list(processes, head = rar5(headerType = 4)) })
        assertEquals(ArchiveProblem.PASSWORD, problem { list(processes, head = rar4(flags = 0x0080)) })
        assertEquals(0, processes.started.size)

        // Solid, locked, with a recovery record: whether those can be read shows when they are.
        assertEquals(1, list(processes, head = rar5(flags = 0x1C)).items.size)
        assertEquals(1, list(processes, head = rar4(flags = 0x004C)).items.size)
    }

    @Test
    fun `a rar cut off in its first bytes is damaged`() {
        val processes = FakeRarProcesses { _, answer -> RarFrames.Writer(answer).problem(ArchiveProblem.BROKEN, "cut") }

        assertEquals(ArchiveProblem.BROKEN, problem { list(processes, head = rar5().copyOf(9)) })
        assertEquals(ArchiveProblem.BROKEN, problem { list(processes, head = rar4().copyOf(8)) })
    }

    @Test
    fun `where nothing reads a rar, it says the app can't`() {
        assertEquals(ArchiveProblem.UNSUPPORTED, problem { list(processes = null) })
    }

    @Test
    fun `both of rar's signatures tell one`() {
        assertEquals(ArchiveFormat.RAR, Archives.format(rar5()))
        assertEquals(ArchiveFormat.RAR, Archives.format(rar4()))
        // RAR 1.4 and its like, whose files nothing here reads.
        assertNull(Archives.format(byteArrayOf(0x52, 0x45, 0x7E, 0x5E) + ByteArray(508)))
        assertNull(Archives.format(rar5().also { it[6] = 2 }))
    }
}
