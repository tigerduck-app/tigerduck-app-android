package org.ntust.app.tigerduck.files.rar

import org.ntust.app.tigerduck.files.ArchiveLimits
import org.ntust.app.tigerduck.files.ArchiveProblem
import org.ntust.app.tigerduck.files.ArchiveProblemException
import org.ntust.app.tigerduck.files.check
import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * One pass over a RAR archive, read by [process], which [close] ends. A thread of its own listens to
 * the process, so the caller only ever waits for a frame, and no longer than it may: until it is
 * interrupted, [deadline] passes, or the process has read and said nothing for
 * [ArchiveLimits.stallMillis], even if the process then takes its time to end.
 */
internal class RarPass(private val process: RarProcess, private val limits: ArchiveLimits, private val deadline: Long) : Closeable {
    /** What was heard, a few frames ahead: past that the process waits for the caller. */
    private val frames = ArrayBlockingQueue<Result<RarFrame>>(4)
    private val listener = thread(name = "rar-answer", isDaemon = true) { listen() }

    private fun listen() {
        try {
            DataInputStream(process.answer.buffered()).use { input ->
                do {
                    val frame = runCatching { RarFrames.read(input) }
                    frames.put(frame)
                } while (frame.getOrNull().let { it is RarFrame.Entry || it is RarFrame.Bytes })
            }
        } catch (_: InterruptedException) {
            // The pass is over with more to hear: nobody is waiting for it.
        } catch (_: IOException) {
            // Only its closing failed.
        }
    }

    /** What the process says next. A problem it names is thrown, as is an answer cut short. */
    fun next(): RarFrame {
        var position = process.position()
        var stalledAt = limits.now() + limits.stallMillis
        while (true) {
            limits.check(deadline)
            val frame = try {
                frames.poll(WAIT_MILLIS, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                // Still marked as interrupted, which is how the page tells a stop from a damaged archive.
                Thread.currentThread().interrupt()
                throw InterruptedIOException("Stopped")
            }
            if (frame != null) {
                val said = frame.getOrThrow()
                if (said is RarFrame.Problem) throw ArchiveProblemException(said.problem, IOException(said.detail))
                return said
            }
            val now = process.position()
            if (now != position) {
                position = now
                stalledAt = limits.now() + limits.stallMillis
            } else if (limits.now() > stalledAt) {
                throw ArchiveProblemException(ArchiveProblem.BROKEN, IOException("The process reading the archive got stuck"))
            }
        }
    }

    override fun close() {
        process.end()
        listener.interrupt()
    }

    private companion object {
        /** How often a wait looks whether the process still reads on. */
        const val WAIT_MILLIS = 100L
    }
}
