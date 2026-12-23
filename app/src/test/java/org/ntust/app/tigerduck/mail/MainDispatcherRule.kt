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

/**
 * viewModelScope runs on Dispatchers.Main, which the plain JVM doesn't have.
 *
 * kotlinx-coroutines-test throws when another thread read Main while it was being set (#954). It
 * throws from that set, or, when the read saw the set but was over before the set was, from the
 * next one, which then sets nothing. So the rule sets Main until two sets in a row met no read:
 * the second one throws what the first left behind.
 */
class MainDispatcherRule(
    val dispatcher: TestDispatcher = UnconfinedTestDispatcher(),
    /** Sets Main, or resets it given null: kotlinx-coroutines-test's, but for this rule's own test. */
    private val setMain: (TestDispatcher?) -> Unit = { if (it != null) Dispatchers.setMain(it) else Dispatchers.resetMain() },
) : TestWatcher() {

    /** A read met here is an earlier test's, so it is only reported: this test did nothing yet. */
    override fun starting(description: Description) {
        set(dispatcher)?.let { System.err.println("MainDispatcherRule: before $description, ${it.message}") }
    }

    /** A read met here fails this test, which left something running, and not the next one. */
    override fun finished(description: Description) {
        set(null)?.let { throw it }
    }

    /** Sets Main to [to], and returns an error naming the code whose read met a set, if any did. */
    private fun set(to: TestDispatcher?): AssertionError? {
        var met: AssertionError? = null
        var clean = 0
        repeat(TRIES) {
            try {
                setMain(to)
                if (++clean == 2) return met
            } catch (e: IllegalStateException) {
                if (e.message?.contains("concurrently") != true) throw e
                met = met ?: AssertionError("Dispatchers.Main was read on another thread while a rule set it, by ${readerOf(e)}", e)
                clean = 0
            }
        }
        throw checkNotNull(met)
    }

    private companion object {
        const val TRIES = 10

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
