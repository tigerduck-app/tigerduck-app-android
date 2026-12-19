package org.ntust.app.tigerduck.shared

/**
 * The waits between automatic posts of a stored password the school or the library refused: 10
 * seconds, 1 minute and 5 minutes after the first three refusals in a row, then 6 hours each time,
 * so a password changed elsewhere goes out four times a day. As on the iPhone
 * (`storedPasswordRetryDelay`). In `:shared`, as the library's sign-in runs on the watch too.
 *
 * After a post whose answer never came (a timeout, a dropped connection), not [answered], the wait
 * stops growing at 5 minutes: a poor network alone never reaches the 6 hours (#928).
 */
object StoredPasswordSchedule {
    private val QUICK_RETRIES_MS = longArrayOf(10_000L, 60_000L, 5 * 60_000L)
    private const val SLOW_RETRY_MS = 6 * 60 * 60_000L

    /** How many of the quick waits there are, which a device the old latch held has spent. */
    val quickRetries: Int get() = QUICK_RETRIES_MS.size

    /** The wait after the [refusals]th refusal in a row, the last of them [answered] or not. */
    fun delayMs(refusals: Int, answered: Boolean = true): Long = when {
        refusals <= QUICK_RETRIES_MS.size -> QUICK_RETRIES_MS[maxOf(refusals, 1) - 1]
        answered -> SLOW_RETRY_MS
        else -> QUICK_RETRIES_MS.last()
    }

    /**
     * When the next post may go after [refusals] in a row, the last at [refusedAt] and [answered]
     * or not, or null with none: never sooner than [askedMs], what the server's Retry-After asked
     * the last one to wait, which is honored up to the 6 hours. Measured from that refusal, so a
     * clock set back before it lets the post go at [now] rather than stretching the wait.
     */
    fun retryAt(refusals: Int, refusedAt: Long, now: Long, answered: Boolean = true, askedMs: Long? = null): Long? = when {
        refusals <= 0 -> null
        refusedAt > now -> now
        else -> refusedAt + maxOf(delayMs(refusals, answered), (askedMs ?: 0L).coerceIn(0L, SLOW_RETRY_MS))
    }
}
