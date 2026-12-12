package org.ntust.app.tigerduck.crash

import java.io.FilterInputStream
import java.io.InputStream
import java.io.InputStreamReader

/**
 * Reads an ANR's frames from the trace its exit info holds (`ApplicationExitInfo.getTraceInputStream`):
 * the block of the thread named `main`, and in it only the Java and Kotlin frames, the `at` lines,
 * top first. The rest of the trace, every other thread, the command line, the locks and what holds
 * them, is never read into a report. At most [MAX_BYTES] of a trace is read, and a line longer than
 * [MAX_LINE] is skipped without being kept, so a broken trace costs no more memory than that.
 */
internal object AnrTraces {

    /** The most of a trace read: the main thread comes near its start. */
    const val MAX_BYTES = 4 shl 20

    /** The longest line kept; a frame's is far shorter. */
    private const val MAX_LINE = 2048

    /** A Java frame line: `at class.method(file:line)`, or `(Native method)` or `(Unknown Source:4)`. */
    private val FRAME = Regex("""^\s*at ([^\s(]+)\.([^.\s(]+)\((.*)\)\s*$""")
    private val LOCATION = Regex("""[^:]+:\d+""")

    /** The main thread's frames, at most 64; none when the trace has no main thread this can read. */
    fun mainThreadFrames(input: InputStream): List<CrashFrame> {
        val frames = mutableListOf<CrashFrame>()
        var inMain = false
        for (line in lines(input)) {
            if (!inMain) {
                inMain = line?.startsWith("\"main\" ") == true
                continue
            }
            // Too long to be a frame's.
            if (line == null) continue
            // A thread's block ends with a blank line.
            if (line.isBlank() || frames.size == CrashReport.MAX_FRAMES) break
            val match = FRAME.matchEntire(line) ?: continue
            val (className, method, inside) = match.destructured
            frames += CrashFrame(
                image = className,
                symbol = method,
                location = inside.takeIf(LOCATION::matches),
                inApp = isAppClass(className),
            )
        }
        return frames
    }

    /** [input]'s lines, from its first [MAX_BYTES], each null when longer than [MAX_LINE]. */
    private fun lines(input: InputStream): Sequence<String?> = sequence {
        val reader = InputStreamReader(Capped(input, MAX_BYTES.toLong()), Charsets.UTF_8)
        val buffer = CharArray(8192)
        val line = StringBuilder()
        var tooLong = false
        while (true) {
            val count = reader.read(buffer)
            if (count < 0) break
            for (index in 0 until count) {
                val char = buffer[index]
                when {
                    char == '\n' -> {
                        yield(if (tooLong) null else line.toString())
                        line.setLength(0)
                        tooLong = false
                    }
                    tooLong -> Unit
                    line.length < MAX_LINE -> line.append(char)
                    else -> {
                        tooLong = true
                        line.setLength(0)
                    }
                }
            }
        }
        if (tooLong || line.isNotEmpty()) yield(if (tooLong) null else line.toString())
    }

    /** [input], ending after [left] bytes. */
    private class Capped(input: InputStream, private var left: Long) : FilterInputStream(input) {
        override fun read(): Int {
            if (left <= 0) return -1
            return super.read().also { if (it >= 0) left-- }
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            val count = super.read(b, off, minOf(len.toLong(), left).toInt())
            if (count > 0) left -= count
            return count
        }
    }
}
