package org.ntust.app.tigerduck.network

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.ntust.app.tigerduck.network.model.MoodleAssignmentsCourse

/**
 * The assignments of the courses the last round knew, asked for while Moodle's list of enrolled
 * courses is still on its way rather than after it, as on the iPhone (tigerduck-app#1319): most
 * rounds find the same courses. The round takes it up in [of], asks for a course that is new and
 * leaves out one that is gone.
 *
 * [ask] is one request with the token it is handed. Nothing here renews the token or signs in, so
 * the early request posts no password: when it fails, whatever for, the round asks for everything
 * itself, with its retries and its renewal.
 *
 * It runs on [scope], so a page that goes away leaves it to the others. [now] is a monotonic clock.
 */
internal class EarlyAssignments(
    private val scope: CoroutineScope,
    private val windowMs: Long,
    private val now: () -> Long,
    private val ask: suspend (token: String, courseIds: List<Int>) -> List<MoodleAssignmentsCourse>,
) {
    private class Answer(val courseIds: Set<Int>, val courses: List<MoodleAssignmentsCourse>)

    private class Asked(val token: String, val atMs: Long, val answer: Deferred<Answer?>) {
        var taken = false
    }

    private val lock = Any()
    private var asked: Asked? = null

    /**
     * Asks for the assignments of [knownIds] under [token], unless that was done within [windowMs]:
     * the pages that load together share one round. Nothing without a token.
     */
    fun start(token: String?, knownIds: suspend () -> List<Int>) = synchronized(lock) {
        if (token.isNullOrEmpty() || asked?.let { it.token == token && isRecent(it) } == true) return@synchronized
        asked = Asked(token, now(), scope.async {
            try {
                val ids = knownIds()
                if (ids.isEmpty()) null else Answer(ids.toSet(), ask(token, ids))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        })
    }

    /**
     * The courses of [courseIds] with their assignments, for a round under [token]: the early
     * answer's, once, and [ask]'s for the rest. Throws what that throws.
     */
    suspend fun of(token: String, courseIds: List<Int>): List<MoodleAssignmentsCourse> {
        val early = take(token) ?: return ask(token, courseIds)
        val missing = courseIds.filter { it !in early.courseIds }
        val known = early.courses.filter { it.id in courseIds }
        return if (missing.isEmpty()) known else known + ask(token, missing)
    }

    private suspend fun take(token: String): Answer? {
        val early = synchronized(lock) {
            asked?.takeIf { it.token == token && !it.taken && isRecent(it) }?.also { it.taken = true }
        } ?: return null
        return try {
            early.answer.await()
        } catch (_: CancellationException) {
            // [cancel]'s, unless the round itself was cancelled.
            currentCoroutineContext().ensureActive()
            null
        }
    }

    private fun isRecent(asked: Asked) = now() - asked.atMs < windowMs

    /** Forgets an answer that has landed, for a refresh the user asked for; as `SharedFetch.expire`. */
    fun expire() = synchronized(lock) { if (asked?.answer?.isCompleted == true) asked = null }

    /** For a sign-out: stops the request and forgets its answer. */
    fun cancel() = synchronized(lock) {
        asked?.answer?.cancel()
        asked = null
    }
}
