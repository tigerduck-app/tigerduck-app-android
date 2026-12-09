package org.ntust.app.tigerduck.auth

import android.content.Context
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.ntust.app.tigerduck.util.JvmContext

/**
 * Every automatic post of the stored password is known to [PasswordPosts], from right before it
 * goes out until its answer is read, so a failed request that sent it, or failed while one was
 * out, is never asked again (#882). A post that never went out is no post. Made-up account.
 */
class PasswordPostsTest {

    private val prefs = JvmContext().getSharedPreferences("password-posts-test", Context.MODE_PRIVATE)
    private val latch = PersistedStoredPasswordLatch(prefs, now = { 1_800_000_000_000L }) { STUDENT to PASSWORD }

    private suspend fun <T> post(generation: Int = latch.generation, post: suspend () -> T): T = latch.postAutomatically(
        generation = generation,
        studentId = STUDENT,
        password = PASSWORD,
        refused = { IllegalStateException("refused") },
        stale = { IllegalStateException("stale") },
        post = post,
    )

    @Test
    fun `an automatic post is out from right before it goes until its answer is read`() = runBlocking {
        val before = PasswordPosts.mark()

        val outWhilePosting = post { PasswordPosts.sentSince(before) }

        assertTrue("out while it posts", outWhilePosting)
        assertTrue("sent, once it is done", PasswordPosts.sentSince(before))
        assertFalse("nothing since", PasswordPosts.sentSince(PasswordPosts.mark()))
    }

    @Test
    fun `a post that failed still went out`() = runBlocking {
        val before = PasswordPosts.mark()

        try {
            post { throw java.net.SocketTimeoutException("the answer never came") }
            fail("the failure should reach the caller")
        } catch (_: java.net.SocketTimeoutException) {
        }

        assertTrue(PasswordPosts.sentSince(before))
    }

    @Test
    fun `a post stopped before it went out is none`() = runBlocking {
        val before = PasswordPosts.mark()

        try {
            post(generation = latch.generation + 1) { "never runs" }
            fail("a stale sign-in should not post")
        } catch (_: IllegalStateException) {
        }

        assertFalse(PasswordPosts.sentSince(before))
    }

    private companion object {
        const val STUDENT = "TEST00001"
        const val PASSWORD = "made-up-password"
    }
}
