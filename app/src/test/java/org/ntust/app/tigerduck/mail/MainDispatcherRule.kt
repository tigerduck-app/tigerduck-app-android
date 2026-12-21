@file:OptIn(ExperimentalCoroutinesApi::class)

package org.ntust.app.tigerduck.mail

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

/** viewModelScope runs on Dispatchers.Main, which the plain JVM doesn't have. */
class MainDispatcherRule(val dispatcher: TestDispatcher = UnconfinedTestDispatcher()) : TestWatcher() {
    override fun starting(description: Description) = set { Dispatchers.setMain(dispatcher) }
    override fun finished(description: Description) = set { Dispatchers.resetMain() }

    /**
     * [change]s Main. kotlinx-coroutines-test throws when another thread read Main while it was
     * being set, by this rule or by the last one in the JVM, often before it sets anything: the
     * test would then run on a Main not its own, and fail some other way (#954). So Main is set
     * again, a few times at most, and the test fails here, naming the code that read it.
     */
    private fun set(change: () -> Unit) {
        var concurrent: IllegalStateException? = null
        repeat(TRIES) {
            try {
                change()
            } catch (e: IllegalStateException) {
                if (e.message?.contains("concurrently") != true) throw e
                if (concurrent == null) concurrent = e
                return@repeat
            }
            concurrent?.let { throw readAsSet(it) } ?: return
        }
        throw readAsSet(concurrent!!)
    }

    private companion object {
        const val TRIES = 5

        fun readAsSet(concurrent: IllegalStateException) =
            AssertionError("Dispatchers.Main was read on another thread while a rule set it, by ${readerOf(concurrent)}", concurrent)

        /**
         * The frames, outside kotlinx-coroutines, of the code that read Main: the exception's own
         * when the read found the set going on. When the set found a read going on, the cause's:
         * kotlinx-coroutines-test keeps only the last read of Main, which may be another one.
         */
        fun readerOf(concurrent: IllegalStateException): String {
            val reader = concurrent.cause?.takeIf { it.message == "reader location" } ?: concurrent
            return reader.stackTrace
                .filterNot { it.className.startsWith("kotlinx.coroutines.") || it.className.startsWith("java.") }
                .take(8)
                .joinToString(" <- ")
        }
    }
}
