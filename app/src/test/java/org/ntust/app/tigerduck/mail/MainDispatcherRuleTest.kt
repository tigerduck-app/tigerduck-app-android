@file:OptIn(ExperimentalCoroutinesApi::class)

package org.ntust.app.tigerduck.mail

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestDispatcher
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.Description
import org.junit.runners.model.Statement

/**
 * The rule when another thread reads Main as it is set (#954). Main is a [ScriptedMain] here, so
 * each test says which set a read meets, and no thread has to win a race for it.
 */
class MainDispatcherRuleTest {

    /** A Main that throws as kotlinx-coroutines-test's does, for the reads the test says it met. */
    private class ScriptedMain {
        var current: TestDispatcher? = null

        /** What a read that met a set left for the next set to throw. */
        var leftBehind: Throwable? = null

        /** A read that sees the next set and is over before it: that set returns. */
        var readSeesNextSet = false

        /** A read still going on as the next set starts: that set throws, and sets nothing. */
        var readBlocksNextSet = false

        fun set(to: TestDispatcher?) {
            leftBehind?.let {
                leftBehind = null
                throw it
            }
            if (readBlocksNextSet) {
                readBlocksNextSet = false
                throw usedConcurrently("reader location")
            }
            current = to
            if (readSeesNextSet) {
                readSeesNextSet = false
                leftBehind = usedConcurrently("other writer location")
            }
        }

        private fun usedConcurrently(location: String) =
            IllegalStateException("Dispatchers.Main is used concurrently with setting it", Throwable(location))
    }

    private val scripted = ScriptedMain()
    private val rule = MainDispatcherRule(setMain = scripted::set)

    /** Runs a test that does [body] under the rule, and returns what failed it. */
    private fun run(body: () -> Unit = {}): Throwable? = runCatching {
        rule.apply(
            object : Statement() {
                override fun evaluate() {
                    assertSame("the test's Main", rule.dispatcher, scripted.current)
                    body()
                }
            },
            Description.EMPTY,
        ).evaluate()
    }.exceptionOrNull()

    private fun assertNamesTheReader(failure: Throwable?) {
        assertTrue("$failure", failure is AssertionError)
        assertTrue(failure?.message, "ScriptedMain" in failure?.message.orEmpty())
    }

    @Test
    fun `a read that meets the reset fails the test it ran in, naming the reader, and not the next`() {
        assertNamesTheReader(run { scripted.readSeesNextSet = true })
        assertNull("left for the next test", scripted.leftBehind)
        assertNull(scripted.current)

        assertNull(run())
    }

    @Test
    fun `a reset a read stops is made again`() {
        assertNamesTheReader(run { scripted.readBlocksNextSet = true })
        assertNull(scripted.current)
    }

    @Test
    fun `a read an earlier test left does not fail this one, which runs on the rule's Main`() {
        scripted.readSeesNextSet = true
        scripted.set(null)
        assertNull(run())

        scripted.readBlocksNextSet = true
        assertNull(run())

        scripted.readSeesNextSet = true
        assertNull(run())
    }
}
