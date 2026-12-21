package org.ntust.app.tigerduck.util

import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.ServiceLoader

/**
 * The probe that names where a leaked coroutine exception came from (#954). None is thrown here:
 * one that reached the global handler would fail a later runTest in this JVM, as the probe says.
 */
class LeakedCoroutineProbeTest {

    @Test
    fun `kotlinx-coroutines finds the probe among its exception handlers`() {
        // As kotlinx-coroutines loads them: through its own class loader.
        val handlers = ServiceLoader.load(CoroutineExceptionHandler::class.java, CoroutineExceptionHandler::class.java.classLoader)

        assertTrue(handlers.any { it is LeakedCoroutineProbe })
    }

    @Test
    fun `it names the test that is running`() {
        val running = LeakedCoroutineProbe.runningTests()

        assertTrue("$running", running.any { it.endsWith("LeakedCoroutineProbeTest.it names the test that is running") })
    }

    @Test
    fun `it names the code that waits for a withContext`() {
        val frames = runBlocking { withContext(Dispatchers.Default) { LeakedCoroutineProbe.callerFrames(coroutineContext) } }

        assertTrue("$frames", frames.any { it.className.startsWith(LeakedCoroutineProbeTest::class.java.name) })
    }
}
