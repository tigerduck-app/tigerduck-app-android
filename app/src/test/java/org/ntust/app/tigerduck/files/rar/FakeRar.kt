package org.ntust.app.tigerduck.files.rar

import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.ntust.app.tigerduck.files.ArchiveItem
import org.ntust.app.tigerduck.files.ArchiveLimits
import org.ntust.app.tigerduck.files.ArchiveListing
import org.ntust.app.tigerduck.files.ArchiveProblem
import org.ntust.app.tigerduck.files.ArchiveProblemException
import org.ntust.app.tigerduck.files.ArchiveSource
import org.ntust.app.tigerduck.files.Archives
import kotlin.concurrent.thread
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.channels.Channels
import java.nio.channels.Pipe
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** An entry a [FakeRarReader] holds: what it says of itself, and the bytes it then gives. */
internal class FakeRarEntry(val entry: RarEntry, val data: ByteArray = ByteArray(0))

internal fun rarFile(
    name: String,
    data: ByteArray = "fake".toByteArray(),
    size: Long? = data.size.toLong(),
    modified: Long? = 1_700_000_000L,
    kind: RarEntryKind = RarEntryKind.FILE,
    encrypted: Boolean = false,
) = FakeRarEntry(RarEntry(name.toByteArray(), kind, encrypted, size, modified), data)

/** Reads [entries] as rar-reader would a RAR archive of them, a few bytes of a file at a time. */
internal class FakeRarReader(private val entries: List<FakeRarEntry>, private val before: (index: Int) -> Unit = {}) : RarReader {
    private var index = -1
    private var at = 0
    var closed = false
        private set

    override fun next(): RarEntry? {
        before(++index)
        at = 0
        return entries.getOrNull(index)?.entry
    }

    /** How many bytes of each entry were read. */
    val given = IntArray(entries.size)

    override fun read(into: ByteArray): Int {
        val data = entries[index].data
        if (at == data.size) return -1
        val count = minOf(into.size, data.size - at)
        data.copyInto(into, 0, at, at + count)
        at += count
        given[index] += count
        return count
    }

    override fun close() {
        closed = true
    }
}

/**
 * Processes that are threads of the test's own, each answering with [serve] over a real pipe. Ending
 * one closes its side of it, as the system does for a process that is gone.
 */
internal class FakeRarProcesses(private val serve: FakeRarProcess.(entry: Int?, answer: OutputStream) -> Unit) : RarProcesses {
    val started = CopyOnWriteArrayList<FakeRarProcess>()

    override fun start(entry: Int?): RarProcess = FakeRarProcess().also { process ->
        started += process
        thread(name = "fake-rar", isDaemon = true) {
            try {
                process.serve(entry, process.out)
            } catch (_: Exception) {
                // Its side of the pipe went away with it.
            } finally {
                process.out.close()
            }
        }
    }

    companion object {
        /** Processes that read an archive of [entries] as the app's own do. */
        fun holding(vararg entries: FakeRarEntry) =
            FakeRarProcesses { entry, answer -> RarServing.answer({ FakeRarReader(entries.asList()) }, entry, solid = false, answer) }
    }
}

internal class FakeRarProcess : RarProcess {
    private val pipe = Pipe.open()
    val out: OutputStream = Channels.newOutputStream(pipe.sink())
    private val ending = CountDownLatch(1)

    /** What [end] leaves running, for a process the system is slow to end. */
    @Volatile
    var survivesItsEnd = false

    @Volatile
    var readTo = 0L

    val ended: Boolean get() = ending.count == 0L

    /** Runs on without an answer until it is ended, as a decoder in an endless loop does. */
    fun hang() {
        ending.await()
        if (survivesItsEnd) Thread.sleep(60_000)
    }

    /** Whether it was ended within [millis]. */
    fun awaitEnd(millis: Long = 5_000): Boolean = ending.await(millis, TimeUnit.MILLISECONDS)

    override val answer: InputStream = Channels.newInputStream(pipe.source())

    override fun position(): Long = readTo

    override fun end() {
        ending.countDown()
        if (!survivesItsEnd) pipe.sink().close()
    }
}

/** The first bytes of a RAR archive of today (RAR 5.0) whose main header has [flags]. */
internal fun rar5(flags: Int = 0, headerType: Int = 1, extra: Boolean = false): ByteArray =
    byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x01, 0x00) +
        // Its checksum, size, type and flags, the size of its extra area if it has one, and the archive's flags.
        byteArrayOf(1, 2, 3, 4) +
        (if (extra) byteArrayOf(6, headerType.toByte(), 1, 2, flags.toByte(), 0, 0) else byteArrayOf(3, headerType.toByte(), 0, flags.toByte())) +
        ByteArray(64)

/** The first bytes of an older one (RAR 1.5 to 4). */
internal fun rar4(flags: Int = 0): ByteArray =
    byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x00) +
        byteArrayOf(1, 2, 0x73, flags.toByte(), (flags shr 8).toByte(), 13, 0) + ByteArray(64)

/** A RAR archive whose first bytes are [head], [size] bytes long, read by [processes]. */
internal fun rarSource(processes: RarProcesses?, head: ByteArray = rar5(), size: Long = 1_000, name: String = "fake.rar") =
    ArchiveSource(name, size, processes) { org.apache.commons.compress.utils.SeekableInMemoryByteChannel(head) }

/** What a test of RAR archives lists and takes out of one that [RarProcesses] read. */
abstract class RarTestCase {

    @get:Rule
    val temp = TemporaryFolder()

    internal fun list(processes: RarProcesses?, limits: ArchiveLimits = ArchiveLimits(), head: ByteArray = rar5()): ArchiveListing =
        Archives.list(rarSource(processes, head), limits)

    internal fun extract(
        processes: RarProcesses,
        item: ArchiveItem,
        limits: ArchiveLimits = ArchiveLimits(),
        size: Long = 1_000,
        into: File = temp.newFolder(),
    ): File = Archives.extract(rarSource(processes, size = size), item, into, limits)

    internal fun problem(block: () -> Any): ArchiveProblem = try {
        block()
        throw AssertionError("nothing was wrong")
    } catch (e: ArchiveProblemException) {
        e.problem
    }

    internal fun item(path: String, index: Int = 0, size: Long? = 4) =
        ArchiveItem(index, path, size, modified = null, isDirectory = false, problem = null)
}
