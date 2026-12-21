package org.ntust.app.tigerduck.mail

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A test's teardown of several scopes (#954): one that never ends keeps none of the others going, and fails the test. */
class CancelAndJoinAllTest {

    @Test
    fun `every scope ends and is waited for, and a stuck one fails the teardown after the rest`() {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val stuck = CoroutineScope(Job() + Dispatchers.Default)
        stuck.launch {
            withContext(NonCancellable) {
                entered.complete(Unit)
                release.await()
            }
        }
        try {
            // Past the point a cancellation could stop it: cancelled before it ran, it would end at once.
            runBlocking { withTimeout(5_000) { entered.await() } }
            // Unconfined: each runs to its wait at once, and ends inside the cancel, on no other thread.
            val later = List(2) { CoroutineScope(Job() + Dispatchers.Unconfined).also { it.launch { awaitCancellation() } } }

            val failure = runCatching { cancelAndJoinAllBlocking(listOf(stuck) + later, timeoutMs = 200) }.exceptionOrNull()

            assertTrue("$failure", failure is AssertionError)
            assertEquals(1, failure!!.suppressed.size)
            // Cancelled and waited for though the one before them never ended.
            later.forEach { assertTrue(it.coroutineContext.job.isCompleted) }
            assertFalse(stuck.coroutineContext.job.isCompleted)
        } finally {
            release.complete(Unit)
            // Cancelled here as well: if the wait for it to enter gave up, the helper never ran, and
            // its scope's Job(), which nothing else completes, would keep the join waiting for good.
            stuck.cancel()
            runBlocking { withTimeout(5_000) { stuck.coroutineContext.job.join() } }
        }
    }

    @Test
    fun `scopes that end pass, and the step after the cancellations runs once`() {
        val ran = mutableListOf<String>()
        val scopes = List(3) { CoroutineScope(Job() + Dispatchers.Default).also { it.launch { awaitCancellation() } } }

        cancelAndJoinAllBlocking(scopes) { ran += "after cancel" }

        assertEquals(listOf("after cancel"), ran)
        scopes.forEach { assertTrue(it.coroutineContext.job.isCompleted) }
    }
}
