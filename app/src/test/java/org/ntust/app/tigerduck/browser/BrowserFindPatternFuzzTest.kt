package org.ntust.app.tigerduck.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Collections
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * [BrowserFindPatternFuzz] in a JVM of its own with a 64 MB heap, which stops at once if it runs
 * out of memory: every expression the reading lets through must compile, small and fast, as RE2/J
 * reads it. Three seeds of 1500 expressions each. Its output is read as it comes, so a JVM that
 * hangs is stopped at the time limit rather than holding the test, and it is stopped however the
 * test ends.
 */
class BrowserFindPatternFuzzTest {

    @Test(timeout = 300_000)
    fun `every expression the reading lets through compiles small and fast`() {
        val java = ProcessHandle.current().info().command().orElse("java")
        for (seed in SEEDS) {
            val process = ProcessBuilder(
                java, "-Xmx64m", "-XX:+ExitOnOutOfMemoryError",
                "-cp", System.getProperty("java.class.path"),
                BrowserFindPatternFuzz::class.java.name, seed.toString(), COUNT.toString(),
            ).redirectErrorStream(true).start()
            val output = Collections.synchronizedList(mutableListOf<String>())
            try {
                val reader = thread(isDaemon = true) { process.inputStream.bufferedReader().forEachLine { output += it } }
                if (!process.waitFor(LIMIT_SECONDS, TimeUnit.SECONDS)) fail("seed $seed ran past $LIMIT_SECONDS s:\n" + tail(output))
                reader.join(5_000)
            } finally {
                // However the test ends, the whole run's own time limit included, the JVM goes with it.
                if (process.isAlive) process.destroyForcibly()
            }
            assertEquals("seed $seed:\n" + tail(output), 0, process.exitValue())
            val done = synchronized(output) { output.last { it.startsWith("DONE") } }
            println(done)
            // The grammar reaches RE2/J often enough to say something: about one in six is let through.
            val accepted = Regex("""(\d+) accepted""").find(done)!!.groupValues[1].toInt()
            val compiled = Regex("""(\d+) compiled""").find(done)!!.groupValues[1].toInt()
            assertTrue(done, accepted >= COUNT / 10)
            assertEquals(done, accepted, compiled)
        }
    }

    /** The last lines out, the last pattern tried among them. */
    private fun tail(output: List<String>): String = synchronized(output) {
        val lastTry = output.lastOrNull { it.startsWith("TRY ") }
        output.filter { !it.startsWith("TRY ") || it == lastTry }.takeLast(20).joinToString("\n")
    }

    private companion object {
        val SEEDS = listOf(20261130L, 1L, 42L)
        const val COUNT = 1500
        const val LIMIT_SECONDS = 240L
    }
}
