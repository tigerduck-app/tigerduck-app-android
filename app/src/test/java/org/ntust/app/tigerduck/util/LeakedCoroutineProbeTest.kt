package org.ntust.app.tigerduck.util

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.ServiceLoader
import java.util.concurrent.Executors
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * The probe that names where a leaked coroutine exception came from (#954). The one exception
 * thrown here for it is taken back from kotlinx-coroutines-test's collector before the test ends,
 * so no later runTest in this JVM fails for it.
 */
class LeakedCoroutineProbeTest {

    @Test
    fun `kotlinx-coroutines finds the probe among its exception handlers`() {
        // As kotlinx-coroutines loads them: through its own class loader.
        val handlers = ServiceLoader.load(CoroutineExceptionHandler::class.java, CoroutineExceptionHandler::class.java.classLoader)

        assertTrue(handlers.any { it is LeakedCoroutineProbe })
    }

    @Test
    fun `the probe hears an exception no coroutine took, thrown outside any runTest`() {
        val leaked = IllegalStateException("leaked on purpose")
        val heard = CompletableDeferred<Throwable>()
        LeakedCoroutineProbe.heard = { if (it === leaked) heard.complete(it) }
        // A thread whose own handler stays quiet: the exception ends there after the handlers.
        val quiet = Executors.newSingleThreadExecutor { Thread(it, "leak").apply { setUncaughtExceptionHandler { _, _ -> } } }
        try {
            runBlocking { CoroutineScope(SupervisorJob() + quiet.asCoroutineDispatcher()).launch { throw leaked }.join() }

            assertSame(leaked, runBlocking { withTimeout(5_000) { heard.await() } })
        } finally {
            LeakedCoroutineProbe.heard = null
            quiet.shutdown()
            takeBack(leaked)
        }
    }

    /**
     * Takes [leaked] back from kotlinx-coroutines-test's collector, which keeps an exception thrown
     * between tests for the next runTest in this JVM once any runTest has run in it: an empty one
     * gets it here instead. Any other exception it gets fails this test: an earlier test leaked it.
     */
    private fun takeBack(leaked: Throwable) {
        val failure = runCatching { runTest { } }.exceptionOrNull() ?: return
        // UncaughtExceptionsBeforeTest, which kotlinx-coroutines-test keeps internal.
        val before = failure.javaClass.name == "kotlinx.coroutines.test.UncaughtExceptionsBeforeTest"
        if (!before || failure.suppressed.any { it !== leaked }) throw failure
    }

    @Test
    fun `a report that cannot be written whole falls back to the class name and throws nothing`() {
        val unreadable = object : RuntimeException() {
            override val message: String get() = error("no message")
        }
        val readable = IllegalStateException("readable")

        for ((context, exception) in listOf(EmptyCoroutineContext to unreadable, Unprintable() to readable)) {
            val report = LeakedCoroutineProbe.report(context, exception)

            assertTrue(report, report.startsWith("LeakedCoroutineProbe: uncaught ${exception.javaClass.name} (the rest of the report failed"))
        }
    }

    /** A context element whose description throws. */
    private class Unprintable : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<Unprintable>

        override fun toString(): String = error("unprintable")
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
