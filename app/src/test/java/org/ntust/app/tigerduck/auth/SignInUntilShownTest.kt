package org.ntust.app.tigerduck.auth

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** A typed sign-in whose caller waits for the school alone (tigerduck-app#1320). */
@OptIn(ExperimentalCoroutinesApi::class)
class SignInUntilShownTest {

    @Test
    fun `the caller goes on once the account shows, and the rest runs to its end`() = runTest {
        val moodle = CompletableDeferred<Unit>()
        var ended = false

        assertTrue(SignInUntilShown(backgroundScope).run { shown -> shown(); moodle.await(); ended = true; true })

        assertFalse(ended)
        moodle.complete(Unit)
        runCurrent()
        assertTrue(ended)
    }

    @Test
    fun `a sign-in that never shows says so`() = runTest {
        assertFalse(SignInUntilShown(backgroundScope).run { false })
    }

    @Test
    fun `a failure before the account shows is the caller's own, one after is not`() = runTest {
        val sut = SignInUntilShown(backgroundScope)
        val failure = IllegalStateException("made up")

        assertSame(failure, runCatching { sut.run { throw failure } }.exceptionOrNull())
        assertTrue(sut.run { shown -> shown(); throw failure })
    }

    @Test
    fun `a caller that goes away before the account shows takes the sign-in with it, after it not`() = runTest {
        val sut = SignInUntilShown(backgroundScope)
        var stopped = false
        val early = launch { sut.run { _ -> try { awaitCancellation() } finally { stopped = true } } }
        runCurrent()
        early.cancel()
        runCurrent()
        assertTrue(stopped)

        val moodle = CompletableDeferred<Unit>()
        var ended = false
        val late = launch { sut.run { shown -> shown(); moodle.await(); ended = true; true } }
        runCurrent()
        late.cancel()
        moodle.complete(Unit)
        runCurrent()
        assertTrue(ended)
    }

    @Test
    fun `another sign-in stops the last one's rest before it starts`() = runTest {
        val sut = SignInUntilShown(backgroundScope)
        val steps = mutableListOf<String>()
        sut.run { shown -> shown(); try { awaitCancellation() } finally { steps += "the first one's rest stopped" } }
        runCurrent()

        sut.run { shown -> steps += "the second one starts"; shown(); true }

        assertEquals(listOf("the first one's rest stopped", "the second one starts"), steps)
    }

    @Test
    fun `a scope that has ended leaves no caller waiting`() = runTest {
        val ended = CoroutineScope(Job()).also { it.cancel() }

        val answer = async { runCatching { SignInUntilShown(ended).run { true } }.exceptionOrNull() }
        runCurrent()

        assertTrue(answer.isCompleted)
        assertTrue(answer.await() is CancellationException)
    }
}
