package org.ntust.app.tigerduck.auth

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Every automatic post of the stored school password, counted as it goes out and held as out until
 * its answer is read ([postAutomatically], the one way such a post is made).
 *
 * What a retry of a failed request reads (#882): an attempt that sent the password, or failed
 * while one was out, is its last, whatever failed. The school may count a post whose answer was
 * lost as a refusal, and a resend as another, toward the account's lockout. Process-wide, so a
 * caller that joined a sign-in another one started is covered too, and one whose attempt merely
 * overlapped another page's sign-in stops as well, the safe way round.
 */
object PasswordPosts {
    private val posted = AtomicLong()
    private val out = AtomicInteger()

    /** Where the count stands, for [sentSince]. */
    fun mark(): Long = posted.get()

    /** Whether a post went out since [mark], or one is out now. */
    fun sentSince(mark: Long): Boolean = posted.get() != mark || out.get() > 0

    /** [post], the password's post through to its answer, counted and held as out meanwhile. */
    suspend fun <T> posting(post: suspend () -> T): T {
        out.incrementAndGet()
        posted.incrementAndGet()
        try {
            return post()
        } finally {
            out.decrementAndGet()
        }
    }
}
