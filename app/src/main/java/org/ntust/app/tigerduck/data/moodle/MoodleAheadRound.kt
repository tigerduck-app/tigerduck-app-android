// Which of the course pages' copies are loaded before their page is first opened, and in what order.
// As iOS's CacheList (tigerduck-app#1348).

package org.ntust.app.tigerduck.data.moodle

import com.google.gson.JsonElement
import com.google.gson.reflect.TypeToken
import org.ntust.app.tigerduck.network.MoodleWebserviceError

/** One kind of copy, for each of [courses]. */
internal class AheadCopies(
    /** What the log on the device calls it: a released one is never renamed. */
    val name: String,
    /** How old a copy gets before it is loaded again; null loads it once. */
    val lifetimeMs: Long?,
    val courses: List<Int>,
    /** Where the page keeps its copy. */
    val cacheName: (courseId: Int) -> String,
    /** Whether a copy stays as it is, however old or missing. */
    val isKept: suspend (courseId: Int) -> Boolean = { false },
    /** Since when a copy is known to be out of date. */
    val newsAtMs: (courseId: Int) -> Long? = { null },
    /** Loads the copy to where the page keeps it, and answers why it could not. */
    val load: suspend (courseId: Int) -> Throwable?,
)

/**
 * One pass over [entries], in their order: each copy that is due, one at a time, as [mayLoad] lets it,
 * at most [DAILY_LIMIT] in a day. A copy asked for, answered or not, waits a day for the next try.
 */
internal class MoodleAheadRound(
    private val cache: MoodleCachePort,
    private val entries: List<AheadCopies>,
    /** Returns once Moodle has been left alone long enough: whether the next copy may still load. */
    private val mayLoad: suspend () -> Boolean,
    private val isOnline: () -> Boolean,
    private val now: () -> Long = System::currentTimeMillis,
) {
    suspend fun run() {
        for (entry in entries) {
            for (courseId in entry.courses) {
                if (!isDue(entry, courseId)) continue
                if (triedInLastDay().size >= DAILY_LIMIT || !mayLoad()) return
                // The student may have opened the page meanwhile.
                if (!isDue(entry, courseId)) continue
                val failure = entry.load(courseId)
                if (failure != null && !wasAsked(failure)) return
                cache.save(triedInLastDay() + ("${entry.name}/$courseId" to now()), now(), LOG_NAME)
                // One Moodle keeps from the student says nothing of the next; any other failure may be Moodle's.
                if (failure != null && failure !is MoodleWebserviceError.AccessDenied) return
            }
        }
    }

    private suspend fun isDue(entry: AheadCopies, courseId: Int): Boolean {
        if ("${entry.name}/$courseId" in triedInLastDay() || entry.isKept(courseId)) return false
        val fetchedAt = cache.load<JsonElement>(JsonElement::class.java, entry.cacheName(courseId))?.second ?: return true
        if (entry.newsAtMs(courseId).let { it != null && it > fetchedAt }) return true
        return entry.lifetimeMs != null && !isWithin(entry.lifetimeMs, fetchedAt)
    }

    private suspend fun triedInLastDay(): Map<String, Long> =
        cache.load<Map<String, Long>>(LOG_TYPE, LOG_NAME)?.first.orEmpty().filterValues { isWithin(DAY_MS, it) }

    /** A time ahead of the clock, which was set back since, is no age at all. */
    private fun isWithin(limitMs: Long, sinceMs: Long): Boolean = now() - sinceMs in 0 until limitMs

    /** Whether Moodle had the request, rather than no network, a pause after a 429 or an ended sign-in stopping it. */
    private fun wasAsked(failure: Throwable): Boolean = when (failure) {
        is MoodleWebserviceError.TransientNetwork -> isOnline()
        is MoodleWebserviceError -> true
        else -> false
    }

    companion object {
        const val DAILY_LIMIT = 20
        const val DAY_MS = 24 * 60 * 60_000L
        const val LOG_NAME = "ahead"
        private val LOG_TYPE = object : TypeToken<Map<String, Long>>() {}.type
    }
}
