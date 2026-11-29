package org.ntust.app.tigerduck.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * [BrowserFindPatternFuzz] in a JVM of its own with a 64 MB heap, which stops at once if it runs
 * out of memory: every expression the bound lets through must compile small and fast, as RE2/J
 * reads it. Three seeds of 1500 expressions each.
 */
class BrowserFindPatternFuzzTest {

    @Test(timeout = 300_000)
    fun `every expression the bound lets through compiles small and fast`() {
        val java = ProcessHandle.current().info().command().orElse("java")
        for (seed in SEEDS) {
            val process = ProcessBuilder(
                java, "-Xmx64m", "-XX:+ExitOnOutOfMemoryError",
                "-cp", System.getProperty("java.class.path"),
                BrowserFindPatternFuzz::class.java.name, seed.toString(), COUNT.toString(),
            ).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readLines()
            assertTrue("seed $seed ran too long", process.waitFor(240, TimeUnit.SECONDS))
            val tail = output.filter { !it.startsWith("TRY ") || it == output.lastOrNull { line -> line.startsWith("TRY ") } }.takeLast(20)
            assertEquals("seed $seed:\n" + tail.joinToString("\n"), 0, process.exitValue())
            val done = output.last { it.startsWith("DONE") }
            println(done)
            // The grammar reaches RE2/J often enough to say something: about one in five compile.
            val compiled = Regex("""(\d+) compiled""").find(done)!!.groupValues[1].toInt()
            assertTrue(done, compiled >= COUNT / 10)
        }
    }

    private companion object {
        val SEEDS = listOf(20261130L, 1L, 42L)
        const val COUNT = 1500
    }
}
