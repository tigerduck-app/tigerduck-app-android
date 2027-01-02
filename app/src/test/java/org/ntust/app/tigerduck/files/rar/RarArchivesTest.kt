package org.ntust.app.tigerduck.files.rar

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.ntust.app.tigerduck.files.ArchiveFormat
import org.ntust.app.tigerduck.files.ArchiveItem
import org.ntust.app.tigerduck.files.ArchiveLimits
import org.ntust.app.tigerduck.files.ArchiveProblem
import org.ntust.app.tigerduck.files.ArchiveProblemException
import org.ntust.app.tigerduck.files.Archives
import kotlin.random.Random
import java.io.DataOutputStream
import java.io.File

/**
 * A RAR archive as the file viewer reads it: what the process that decodes it says, taken for no
 * more than the archive's own word. How long it is waited for is [RarPassTest]'s.
 */
class RarArchivesTest : RarTestCase() {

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
    fun `an entry whose name can't be read is listed by the archive's, and taken out`() {
        val processes = FakeRarProcesses.holding(rarFile("a.txt"), rarFile(""))

        val items = list(processes).items

        assertEquals(listOf("a.txt", "fake"), items.map { it.path })
        assertEquals("fake", extract(processes, items[1]).readText())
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
        assertEquals(ArchiveProblem.BROKEN, problem { list(FakeRarProcesses.holding(rarFile("n".repeat(5_000)))) })
        assertEquals(ArchiveProblem.BROKEN, problem { list(FakeRarProcesses.holding(rarFile("課".repeat(1_400)))) })
    }

    @Test(timeout = 20_000)
    fun `names without end stop the list before they fill the memory`() {
        val processes = FakeRarProcesses { _, answer ->
            val writer = RarFrames.Writer(answer)
            while (true) writer.entry(rarFile("n".repeat(4_000)).entry)
        }

        val listing = list(processes)

        assertEquals(524, listing.items.size)
        assertTrue(listing.truncated)
        assertTrue(processes.started.single().awaitEnd())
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
    fun `encrypted files and links say so, and aren't asked for`() {
        val processes = FakeRarProcesses.holding(
            rarFile("secret.txt", encrypted = true),
            rarFile("shortcut", kind = RarEntryKind.LINK),
            rarFile("private", kind = RarEntryKind.FOLDER, encrypted = true),
        )

        val items = list(processes).items

        assertEquals(listOf(ArchiveProblem.PASSWORD, ArchiveProblem.LINK, null), items.map { it.problem })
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
    fun `a rar says in its first bytes whether its files are packed as one`() {
        assertTrue(RarStart.isSolid(rar5(flags = 0x04)))
        assertTrue(RarStart.isSolid(rar5(flags = 0x0C, extra = true)))
        assertFalse(RarStart.isSolid(rar5(flags = 0x1B)))
        assertFalse(RarStart.isSolid(rar5(flags = 0x04, headerType = 4)))
        assertFalse(RarStart.isSolid(rar5().copyOf(9)))
        // Not one of the older kind: a file in such is refused, not read through.
        assertFalse(RarStart.isSolid(rar4(flags = 0x0008)))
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
