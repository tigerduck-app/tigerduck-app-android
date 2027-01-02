package org.ntust.app.tigerduck.files.rar

import org.ntust.app.tigerduck.files.ArchiveLimits
import org.ntust.app.tigerduck.files.ArchiveProblem
import org.ntust.app.tigerduck.files.ArchiveProblemException
import java.io.IOException
import java.io.OutputStream

/** What the isolated process does with the one archive it is given: reads it, and says what it found. */
internal object RarServing {

    /**
     * Writes [RarFrame]s to [answer] about the archive [open] reads: its entries, or with [entry]
     * that one, counted from 0, and its bytes. Why it can't go on is one of them, and no failure.
     * [solid] is whether the archive's files are packed as one ([RarStart.isSolid]).
     */
    fun answer(open: () -> RarReader, entry: Int?, solid: Boolean, answer: OutputStream) {
        val frames = RarFrames.Writer(answer)
        try {
            try {
                open().use { reader -> Pass(reader, solid, frames).run { if (entry == null) list() else give(entry) } }
            } catch (e: ArchiveProblemException) {
                frames.problem(e.problem, e.cause?.message)
            } catch (e: IOException) {
                throw e
            } catch (e: LinkageError) {
                // No library for this phone's processor, as where a part of the app is missing from an install by hand.
                frames.problem(ArchiveProblem.UNSUPPORTED, e.javaClass.simpleName)
            } catch (e: OutOfMemoryError) {
                frames.problem(ArchiveProblem.TOO_LARGE, e.javaClass.simpleName)
            } catch (e: Throwable) {
                frames.problem(ArchiveProblem.BROKEN, e.javaClass.simpleName)
            }
        } catch (_: IOException) {
            // The app closed its end: it has what it wanted, or the page is gone.
        }
    }

    private class Pass(private val reader: RarReader, private val solid: Boolean, private val frames: RarFrames.Writer) {
        private val buffer = ByteArray(RarFrames.MAX_BYTES)

        fun list() {
            while (true) {
                val entry = reader.next() ?: break
                frames.entry(entry)
                readThrough(entry)
            }
            frames.end()
        }

        fun give(wanted: Int) {
            repeat(wanted) {
                readThrough(reader.next() ?: throw noEntry(wanted))
                frames.gettingOn()
            }
            frames.entry(reader.next() ?: throw noEntry(wanted))
            while (true) {
                val count = reader.read(buffer)
                if (count < 0) break
                frames.bytes(buffer, count)
            }
            frames.end()
        }

        /**
         * Reads through the large [entry] the reader is at, its bytes let go of, if the one after it is
         * packed with it. To go on would do so too, but in a single call, which the app can't tell
         * from one that never ends ([ArchiveLimits.stallMillis]): this says that it gets on.
         */
        private fun readThrough(entry: RarEntry) {
            if (!solid || (entry.size ?: Long.MAX_VALUE) < LARGE) return
            var unsaid = 0
            try {
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    unsaid += count
                    if (unsaid < SAID_EVERY) continue
                    frames.gettingOn()
                    unsaid = 0
                }
            } catch (_: ArchiveProblemException) {
                // Encrypted, or damaged: whether what comes after it can be read, going on shows.
            }
        }

        private fun noEntry(entry: Int) = ArchiveProblemException(ArchiveProblem.BROKEN, IOException("no entry $entry"))
    }

    /**
     * What any phone decodes in far less than the app waits. An entry smaller than that is passed
     * over: reading it checks it too, so one that is damaged would end the list there.
     */
    private const val LARGE = 32L shl 20
    private const val SAID_EVERY = 1 shl 20
}
