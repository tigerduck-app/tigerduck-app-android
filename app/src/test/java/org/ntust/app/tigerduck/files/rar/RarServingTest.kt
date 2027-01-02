package org.ntust.app.tigerduck.files.rar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.files.ArchiveProblem
import org.ntust.app.tigerduck.files.ArchiveProblemException
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.OutputStream

/** What the process that reads a RAR archive says of it. */
class RarServingTest {

    private val asked = mutableListOf<Int>()

    private fun reader(vararg entries: FakeRarEntry) = FakeRarReader(entries.asList()) { asked += it }

    /** What is said of the archive [open] opens, a word for each frame. */
    private fun said(entry: Int?, solid: Boolean = false, open: () -> RarReader): List<String> {
        val out = ByteArrayOutputStream()
        RarServing.answer(open, entry, solid, out)
        val input = DataInputStream(ByteArrayInputStream(out.toByteArray()))
        return buildList {
            while (true) {
                val frame = try {
                    RarFrames.read(input)
                } catch (_: EOFException) {
                    return@buildList
                }
                add(
                    when (frame) {
                        is RarFrame.Entry -> String(frame.entry.name)
                        is RarFrame.Bytes -> "${frame.bytes.size} bytes"
                        is RarFrame.Problem -> "${frame.problem}: ${frame.detail}"
                        RarFrame.GettingOn -> "getting on"
                        RarFrame.End -> "end"
                    },
                )
            }
        }
    }

    @Test
    fun `a listing names every entry, and gives the bytes of none`() {
        val reader = reader(rarFile("a.txt"), rarFile("b.txt"))

        assertEquals(listOf("a.txt", "b.txt", "end"), said(entry = null) { reader })
        assertTrue(reader.closed)
    }

    @Test
    fun `a file is named and given, in pieces, and nothing after it is read`() {
        val reader = reader(rarFile("a.txt"), rarFile("b.bin", ByteArray(100_000)), rarFile("c.txt"))

        assertEquals(listOf("getting on", "b.bin", "65536 bytes", "34464 bytes", "end"), said(entry = 1) { reader })
        assertEquals(listOf(0, 1), asked)
        assertTrue(reader.closed)
    }

    @Test
    fun `a file the archive doesn't hold is a damaged archive`() {
        assertEquals(listOf("getting on", "BROKEN: no entry 2"), said(entry = 2) { reader(rarFile("a.txt")) })
    }

    /** To go on from an entry of a solid archive is to decode it, in one call that says nothing however long it takes. */
    @Test
    fun `a large file of a solid archive is read through on the way, a piece at a time`() {
        val large = 33 shl 20
        fun reader() = reader(rarFile("small", ByteArray(100)), rarFile("large", ByteArray(large)), rarFile("last"))

        val listed = reader()
        assertEquals(listOf("small", "large") + List(33) { "getting on" } + listOf("last", "end"), said(entry = null, solid = true) { listed })
        assertEquals(listOf(0, large, 0), listed.given.toList())

        val given = reader()
        assertEquals(List(35) { "getting on" } + listOf("last", "4 bytes", "end"), said(entry = 2, solid = true) { given })

        // Any other archive is gone on in with a seek.
        val seeking = reader()
        assertEquals(listOf("small", "large", "last", "end"), said(entry = null) { seeking })
        assertEquals(listOf(0, 0, 0), seeking.given.toList())
    }

    @Test
    fun `a file that can't be read through doesn't end a listing by itself`() {
        val unreadable = object : RarReader {
            private val entries = ArrayDeque(listOf(rarFile("locked", size = null, encrypted = true).entry, rarFile("open").entry))
            override fun next() = entries.removeFirstOrNull()
            override fun read(into: ByteArray) = throw ArchiveProblemException(ArchiveProblem.PASSWORD)
            override fun close() = Unit
        }

        assertEquals(listOf("locked", "open", "end"), said(entry = null, solid = true) { unreadable })
    }

    @Test
    fun `what the reader can't read is said, after what it could`() {
        val solid = FakeRarReader(listOf(rarFile("a.txt"))) {
            if (it == 1) throw ArchiveProblemException(ArchiveProblem.UNSUPPORTED, IOException("solid"))
        }

        assertEquals(listOf("a.txt", "UNSUPPORTED: solid"), said(entry = null) { solid })
        assertTrue(solid.closed)
        assertEquals(listOf("PASSWORD: "), said(entry = null) { throw ArchiveProblemException(ArchiveProblem.PASSWORD) })
    }

    @Test
    fun `a library that isn't there, memory that runs out and a reader's own slip are said too`() {
        assertEquals(listOf("UNSUPPORTED: UnsatisfiedLinkError"), said(entry = null) { throw UnsatisfiedLinkError("libarchive-jni.so") })
        assertEquals(listOf("TOO_LARGE: OutOfMemoryError"), said(entry = null) { throw OutOfMemoryError() })
        assertEquals(listOf("BROKEN: IllegalStateException"), said(entry = null) { error("/data/somewhere") })
        assertEquals(listOf("BROKEN: StackOverflowError"), said(entry = null) { throw StackOverflowError() })
    }

    @Test
    fun `with nobody listening any more, it stops`() {
        var pieces = 0
        val gone = object : OutputStream() {
            override fun write(b: Int) = throw IOException("EPIPE")
            override fun write(b: ByteArray, off: Int, len: Int) = throw IOException("EPIPE")
        }
        val endless = object : RarReader {
            override fun next() = rarFile("a.txt").entry
            override fun read(into: ByteArray) = into.size.also { pieces++ }
            override fun close() = Unit
        }

        RarServing.answer({ endless }, entry = 0, solid = false, answer = gone)

        assertTrue("$pieces", pieces <= 1)
    }
}
