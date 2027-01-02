package org.ntust.app.tigerduck.files.rar

import org.ntust.app.tigerduck.files.ArchiveProblem
import org.ntust.app.tigerduck.files.ArchiveProblemException
import java.io.IOException
import java.io.OutputStream

/** What the isolated process does with the one archive it is given: reads it, and says what it found. */
internal object RarServing {

    /**
     * Writes [RarFrame]s to [answer] about the archive [open] reads: its entries, or with [entry]
     * that one, counted from 0, and its bytes. Why it can't go on is one of them, and no failure.
     */
    fun answer(open: () -> RarReader, entry: Int?, answer: OutputStream) {
        val frames = RarFrames.Writer(answer)
        try {
            try {
                open().use { reader -> if (entry == null) list(reader, frames) else give(reader, entry, frames) }
            } catch (e: ArchiveProblemException) {
                frames.problem(e.problem, e.cause?.message)
            } catch (e: LinkageError) {
                // No library for this phone's processor.
                frames.problem(ArchiveProblem.UNSUPPORTED, e.javaClass.simpleName)
            } catch (e: OutOfMemoryError) {
                frames.problem(ArchiveProblem.TOO_LARGE, e.javaClass.simpleName)
            } catch (e: RuntimeException) {
                frames.problem(ArchiveProblem.BROKEN, e.javaClass.simpleName)
            }
        } catch (_: IOException) {
            // The app closed its end: it has what it wanted, or the page is gone.
        }
    }

    private fun list(reader: RarReader, frames: RarFrames.Writer) {
        while (true) frames.entry(reader.next() ?: break)
        frames.end()
    }

    private fun give(reader: RarReader, entry: Int, frames: RarFrames.Writer) {
        repeat(entry) { if (reader.next() == null) throw noEntry(entry) }
        frames.entry(reader.next() ?: throw noEntry(entry))
        val buffer = ByteArray(RarFrames.MAX_BYTES)
        while (true) {
            val count = reader.read(buffer)
            if (count < 0) break
            frames.bytes(buffer, count)
        }
        frames.end()
    }

    private fun noEntry(entry: Int) = ArchiveProblemException(ArchiveProblem.BROKEN, IOException("no entry $entry"))
}
