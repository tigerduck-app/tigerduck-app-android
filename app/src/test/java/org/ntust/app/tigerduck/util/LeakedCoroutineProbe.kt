package org.ntust.app.tigerduck.util

import kotlinx.coroutines.CoroutineExceptionHandler
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.jvm.internal.CoroutineStackFrame

/**
 * Names where a coroutine's exception that reached no handler of its own came from (#954).
 *
 * kotlinx-coroutines hands such an exception to every [CoroutineExceptionHandler] listed in
 * `META-INF/services/kotlinx.coroutines.CoroutineExceptionHandler`, this one included, as well as
 * to kotlinx-coroutines-test's collector. One a test let escape after it ended, such as a
 * coroutine still out on [kotlinx.coroutines.Dispatchers.IO] that comes back to a
 * `Dispatchers.Main` the test's rule has reset, fails the next `runTest` in the same JVM, which
 * did nothing wrong, with `UncaughtExceptionsBeforeTest`. This report, in the standard error of
 * the test or class that was running (Gradle's XML report), names the coroutine, its thread, the
 * test methods running as the probe looked, a moment later, and for a `withContext` the code that
 * waits for it. The test that left the coroutine out is the one whose report holds the lines, or
 * one before it in the same JVM.
 *
 * Between tests, where such a leak lands, the collector only keeps the exception and passes it
 * on, so the probe sees it whatever order the handlers come in. During a `runTest` the collector
 * gives the exception to that test and stops the rest; the probe sees it then too only because it
 * comes first, as the module's own resources come before the libraries on the test classpath, an
 * order nothing promises. It reports in plain JVM tests and in each Robolectric sandbox alike, and
 * sees no exception a coroutine's own handler took, nor a thread's own outside coroutines.
 *
 * It only reports: the exception goes on to the collector and the thread's handler as before.
 */
class LeakedCoroutineProbe : AbstractCoroutineContextElement(CoroutineExceptionHandler), CoroutineExceptionHandler {

    override fun handleException(context: CoroutineContext, exception: Throwable) {
        System.err.println(report(context, exception))
        val _ = runCatching { heard?.invoke(exception) }
    }

    companion object {
        /** For [LeakedCoroutineProbeTest]: told each exception the probe reports. */
        @Volatile
        internal var heard: ((Throwable) -> Unit)? = null

        /**
         * The report on [exception] in [context]. Never throws: kotlinx-coroutines would report a
         * handler that did as a failure of its own, so a message getter or a context element's
         * `toString` that throws leaves only the exception's class name.
         */
        fun report(context: CoroutineContext, exception: Throwable): String = runCatching {
            "LeakedCoroutineProbe: uncaught ${exception.javaClass.name}: ${exception.message}\n" +
                "  coroutine: $context\n" +
                "  thread: ${Thread.currentThread().name}\n" +
                "  tests running: ${runningTests().ifEmpty { listOf("none (between tests)") }.joinToString()}" +
                callerFrames(context).joinToString("") { "\n  waiting in: $it" }
        }.getOrElse { failure ->
            "LeakedCoroutineProbe: uncaught ${exception.javaClass.name} (the rest of the report failed: ${failure.javaClass.name})"
        }

        /**
         * Where the code that called a `withContext` or `coroutineScope` coroutine in [context]
         * waits for it, innermost first: the code that came back to a dispatcher that is gone.
         * Read through kotlinx-coroutines' own field, so empty where it has none.
         */
        fun callerFrames(context: CoroutineContext): List<StackTraceElement> = runCatching {
            val job = context[kotlinx.coroutines.Job] ?: return emptyList()
            val field = generateSequence<Class<*>>(job.javaClass) { it.superclass }
                .firstNotNullOfOrNull { type -> type.declaredFields.firstOrNull { it.name == "uCont" } }
                ?: return emptyList()
            field.isAccessible = true
            generateSequence(field.get(job) as? CoroutineStackFrame) { it.callerFrame }
                .mapNotNull { it.getStackTraceElement() }
                .take(12)
                .toList()
        }.getOrDefault(emptyList())

        /**
         * The test methods, or `@Before` and `@After` methods, that some thread is running now:
         * the frame JUnit calls reflectively, on any thread, Robolectric's test threads included.
         */
        fun runningTests(): List<String> = Thread.getAllStackTraces().values.mapNotNull { frames ->
            val reflective = frames.indexOfFirst {
                it.className == "org.junit.runners.model.FrameworkMethod\$1" && it.methodName == "runReflectiveCall"
            }
            if (reflective < 0) return@mapNotNull null
            frames.take(reflective).lastOrNull { frame ->
                listOf("java.", "jdk.", "sun.").none { frame.className.startsWith(it) }
            }?.let { "${it.className}.${it.methodName}" }
        }.distinct()
    }
}
