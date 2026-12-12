package org.ntust.app.tigerduck.auth

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.ntust.app.tigerduck.network.SsoLoginError
import org.ntust.app.tigerduck.network.isTransientFailure
import java.net.SocketTimeoutException

/**
 * An automatic sign-in that posted the stored password says so in its failure (#882): one that
 * would otherwise be asked again is a [PasswordSentFailure], final for every caller that gets it.
 * A failure before the post, and the school's own answer, stay as they were. Made-up account.
 */
class PasswordSentFailureTest {

    private val latch = InMemoryStoredPasswordLatch()

    private suspend fun <T> post(generation: Int = latch.generation, post: suspend () -> T): T = latch.postAutomatically(
        generation = generation,
        studentId = STUDENT,
        password = PASSWORD,
        refused = { IllegalStateException("refused") },
        stale = { IllegalStateException("stale") },
        post = post,
    )

    private suspend fun failureOf(block: suspend () -> Unit): Throwable {
        try {
            block()
        } catch (e: Exception) {
            return e
        }
        fail("expected a failure")
        throw AssertionError()
    }

    @Test
    fun `a post whose answer never came is final`() = runBlocking {
        val timeout = SocketTimeoutException("the answer never came")

        val failure = failureOf { post { throw timeout } }

        assertTrue(failure is PasswordSentFailure)
        assertSame(timeout, failure.cause)
        assertTrue(!isTransientFailure(failure))
    }

    @Test
    fun `the school's own answer to the post stays what it was`() = runBlocking {
        val refused = SsoLoginError.LoginFailed("wrong password")

        assertSame(refused, failureOf { post { throw refused } })
    }

    @Test
    fun `a sign-in stopped before the password went out is no post`() = runBlocking {
        val failure = failureOf { post(generation = latch.generation + 1) { fail("never runs") } }

        assertEquals("stale", failure.message)
    }

    @Test
    fun `a harvest that fails after its post is final, and one that fails before it is not`() = runBlocking {
        val afterPost = failureOf {
            latch.guardAutomaticHarvest(STUDENT, PASSWORD) { posting ->
                posting.post { "SSO took it" }
                throw SocketTimeoutException("the token step timed out")
            }
        }
        assertTrue(afterPost is PasswordSentFailure)

        val beforePost = SocketTimeoutException("SSO's form never came")
        assertSame(beforePost, failureOf { latch.guardAutomaticHarvest<String>(STUDENT, PASSWORD) { throw beforePost } })
    }

    private companion object {
        const val STUDENT = "B11300001"
        const val PASSWORD = "made-up-password"
    }
}
