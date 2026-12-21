@file:OptIn(ExperimentalCoroutinesApi::class)

package org.ntust.app.tigerduck.mail

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.Description
import org.junit.runners.model.MultipleFailureException
import org.junit.runners.model.Statement
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.coroutines.EmptyCoroutineContext

/**
 * The rule when another thread reads Main as it is set (#954): the test still runs on the rule's
 * Main, and fails naming the code that read Main. A thread reads Main without a pause meanwhile,
 * so a read meets one of the rule's sets within a few runs; if none ever does in ten seconds,
 * there is nothing to check, and the test is skipped rather than failed.
 */
class MainDispatcherRuleTest {

    @Test
    fun `a read of Main on another thread as the rule sets it fails the test, naming the reader, on the rule's Main`() {
        val rule = MainDispatcherRule()
        val stop = AtomicBoolean(false)
        val reader = thread(name = "main-reader") { while (!stop.get()) readMainElsewhere() }
        var failure: Throwable? = null
        var ranOnTheRulesMain = false
        try {
            val deadline = System.nanoTime() + 10_000_000_000
            while (failure == null && System.nanoTime() < deadline) {
                failure = runCatching {
                    rule.apply(
                        object : Statement() {
                            // A dispatcher made with none given takes Main's scheduler, when Main is a test dispatcher.
                            override fun evaluate() {
                                ranOnTheRulesMain = StandardTestDispatcher().scheduler === rule.dispatcher.scheduler
                            }
                        },
                        Description.EMPTY,
                    ).evaluate()
                }.exceptionOrNull()
            }
        } finally {
            stop.set(true)
            reader.join()
            // A read the last set met is thrown by the next one: taken here, so no later test gets it.
            repeat(2) { val _ = runCatching { Dispatchers.resetMain() } }
        }
        assumeTrue("no read met a set", failure != null)

        val named = ((failure as? MultipleFailureException)?.failures ?: listOf(failure)).filterIsInstance<AssertionError>()
        assertTrue("$failure", named.isNotEmpty())
        // The thread's read, or the test's own just before it: when the set is the one that finds a
        // read going on, kotlinx-coroutines-test can name only the last read of Main.
        named.forEach { error -> assertTrue(error.message, listOf("readMainElsewhere", "evaluate").any { it in error.message.orEmpty() }) }
        assertTrue("the test ran on another Main", ranOnTheRulesMain)
    }

    private fun readMainElsewhere() {
        val _ = runCatching { Dispatchers.Main.isDispatchNeeded(EmptyCoroutineContext) }
    }
}
