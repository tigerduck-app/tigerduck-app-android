package org.ntust.app.tigerduck.crash

import java.io.InputStream

/**
 * Reads an ANR's frames from the trace its exit info holds (`ApplicationExitInfo.getTraceInputStream`):
 * the block of the thread named `main`, and in it only the Java and Kotlin frames, the `at` lines,
 * top first. The rest of the trace, every other thread, the command line, the locks and what holds
 * them, is never read into a report.
 */
internal object AnrTraces {

    /** A Java frame line: `at class.method(file:line)`, or `(Native method)` or `(Unknown Source:4)`. */
    private val FRAME = Regex("""^\s*at ([^\s(]+)\.([^.\s(]+)\((.*)\)\s*$""")
    private val LOCATION = Regex("""[^:]+:\d+""")

    /** The main thread's frames, at most 64; none when the trace has no main thread this can read. */
    fun mainThreadFrames(input: InputStream): List<CrashFrame> = input.bufferedReader().useLines { lines ->
        val frames = mutableListOf<CrashFrame>()
        var inMain = false
        for (line in lines) {
            if (!inMain) {
                inMain = line.startsWith("\"main\" ")
                continue
            }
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
        frames
    }
}
