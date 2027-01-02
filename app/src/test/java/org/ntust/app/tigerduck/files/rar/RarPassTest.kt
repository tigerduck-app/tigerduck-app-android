package org.ntust.app.tigerduck.files.rar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.files.ArchiveLimits
import org.ntust.app.tigerduck.files.ArchiveProblem
import kotlin.concurrent.thread
import java.io.InterruptedIOException
import java.util.concurrent.atomic.AtomicReference

/** The process a RAR archive is read by, as the app waits for it: for as long as it gets on, and ended whatever it does. */
class RarPassTest : RarTestCase() {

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
            RarServing.answer({ FakeRarReader(listOf(rarFile("a.txt"))) }, entry, solid = false, answer)
        }

        assertEquals("fake", extract(slow(millis = 1_500), item("a.txt"), ArchiveLimits(stallMillis = 500)).readText())
        // Too slow to read, as any other archive is.
        assertEquals(ArchiveProblem.TOO_LARGE, problem { list(slow(millis = 10_000), ArchiveLimits(stallMillis = 500, timeLimitMillis = 1_000)) })
    }

    @Test(timeout = 20_000)
    fun `one that says it gets on is left to as well, but no longer than the pass may take`() {
        fun busy(millis: Long) = FakeRarProcesses { entry, answer ->
            val until = System.currentTimeMillis() + millis
            while (System.currentTimeMillis() < until) {
                RarFrames.Writer(answer).gettingOn()
                Thread.sleep(20)
            }
            RarServing.answer({ FakeRarReader(listOf(rarFile("a.txt"))) }, entry, solid = false, answer)
        }

        assertEquals(listOf("a.txt"), list(busy(millis = 1_500), ArchiveLimits(stallMillis = 500)).items.map { it.path })
        assertEquals("fake", extract(busy(millis = 1_500), item("a.txt"), ArchiveLimits(stallMillis = 500)).readText())
        assertEquals(ArchiveProblem.TOO_LARGE, problem { list(busy(millis = 10_000), ArchiveLimits(stallMillis = 500, timeLimitMillis = 1_000)) })
    }

    @Test(timeout = 20_000)
    fun `time the app itself stood still isn't held against the process`() {
        val start = System.currentTimeMillis()
        // The clock half a minute on, as after the system froze the app, and the process with it.
        val limits = ArchiveLimits(now = { System.currentTimeMillis().let { if (it - start > 300) it + 30_000 else it } })
        val processes = FakeRarProcesses { entry, answer ->
            Thread.sleep(800)
            RarServing.answer({ FakeRarReader(listOf(rarFile("a.txt"))) }, entry, solid = false, answer)
        }

        assertEquals(listOf("a.txt"), list(processes, limits).items.map { it.path })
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
    fun `every pass has a process of its own, ended once it is over`() {
        val processes = FakeRarProcesses.holding(rarFile("a.txt"))

        val item = list(processes).items.single()
        assertTrue(processes.started.single().ended)
        extract(processes, item)
        extract(processes, item)

        assertEquals(3, processes.started.size)
        assertTrue(processes.started.all { it.ended })
    }
}
