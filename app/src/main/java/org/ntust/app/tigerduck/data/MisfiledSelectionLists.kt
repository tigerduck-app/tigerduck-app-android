// The lists builds before the D03 split kept under the wrong term, which DataMigration's step 6 to 7
// drops. Works on the files alone, before DataCache is used, so their names are kept here as well.

package org.ntust.app.tigerduck.data

import android.util.Log
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.ntust.app.tigerduck.data.cache.atomicWrite
import org.ntust.app.tigerduck.shared.time.AcademicTerm
import org.ntust.app.tigerduck.util.logSummary
import java.io.File

internal object MisfiledSelectionLists {
    private const val TAG = "DataMigration"

    // The term in session, on D01, when course selection split its list (2026-12-21).
    private const val SPLIT_TERM = "1151"

    // 2027-02-01 in Taipei, the first day of the term after it, before which D01 does not list that
    // term. Builds before this read D01 alone, so what they kept of a later term until then is
    // [SPLIT_TERM]'s, whatever the courses kept of it from before say.
    private const val LATER_TERM_ON_D01_FROM_MS = 1_801_411_200_000L

    // Mirror DataCache.
    private const val ROSTERS_FILE = "selection_rosters.json"
    private const val ANSWERED_AT_FILE = "selection_answered_at.json"
    private const val COURSES_PREFIX = "courses_"
    private const val COURSES_SUFFIX = ".json"

    /**
     * Deletes the course selection answer, its time and the fetched courses of each term after
     * [SPLIT_TERM], but for one that is its own: answered since [LATER_TERM_ON_D01_FROM_MS], and
     * with none of [SPLIT_TERM]'s courses, of which some are known. That one stays, with the colors
     * picked on it. A term's answer and cache are judged together, as the cache holds only the
     * courses the later term offers too. In doubt a term goes: a wrong table could stay for good,
     * and a right one is fetched again. [SPLIT_TERM] and the terms before it always stay: D01 was
     * theirs. False when a file could not be written again, as with no storage left: it is as it
     * was, and the next call drops what is still to go.
     *
     * Not the drop lists, which the next answer updates, nor a course added by hand or merged down
     * from the backend, which lives apart (`manual_courses_<term>.json`).
     */
    fun drop(cacheDir: File, userDataDir: File): Boolean {
        val rostersFile = File(userDataDir, ROSTERS_FILE)
        val rosters = readObjectOrDelete(rostersFile)
        val answeredAtFile = File(userDataDir, ANSWERED_AT_FILE)
        val answeredAt = readObjectOrDelete(answeredAtFile)
        val caches = courseCaches(cacheDir)
        fun courseNosOf(term: String) = answeredNos(rosters, term) + caches[term]?.let(::cachedNos).orEmpty()

        val onD01 = courseNosOf(SPLIT_TERM)
        val misfiled = (caches.keys + rosters?.keySet().orEmpty()).filter { term ->
            isAfterSplit(term) &&
                (answeredAtMs(answeredAt, term) < LATER_TERM_ON_D01_FROM_MS || onD01.isEmpty() || courseNosOf(term).any { it in onD01 })
        }
        misfiled.mapNotNull(caches::get).forEach(::delete)
        // The times last, and only with the answers gone: a call after a failed write judges by them again.
        return dropTerms(rostersFile, rosters, misfiled) && dropTerms(answeredAtFile, answeredAt, misfiled)
    }

    /** When [term]'s answer was given; 0 when no build kept it. */
    private fun answeredAtMs(answeredAt: JsonObject?, term: String): Long = runCatching { answeredAt?.get(term)?.asLong }.getOrNull() ?: 0L

    private fun isAfterSplit(term: String): Boolean {
        val split = AcademicTerm.parseExact(SPLIT_TERM) ?: return false
        return AcademicTerm.parseExact(term)?.let { it > split } == true
    }

    /** Each term's `courses_<term>.json` in [dir], by term. */
    private fun courseCaches(dir: File): Map<String, File> = dir.listFiles().orEmpty()
        .filter { it.isFile && it.name.startsWith(COURSES_PREFIX) && it.name.endsWith(COURSES_SUFFIX) }
        .associateBy { it.name.removePrefix(COURSES_PREFIX).removeSuffix(COURSES_SUFFIX) }

    private fun answeredNos(rosters: JsonObject?, term: String): Set<String> =
        runCatching { rosters?.getAsJsonArray(term) }.getOrNull()
            ?.mapNotNull { no -> runCatching { no.asString }.getOrNull() }.orEmpty().toSet()

    // A row that cannot be read is left out alone, as DataCache leaves it out.
    private fun cachedNos(file: File): Set<String> = runCatching { JsonParser.parseString(file.readText()).asJsonArray }
        .getOrNull()?.mapNotNull { row -> runCatching { row.asJsonObject["courseNo"].asString }.getOrNull() }.orEmpty().toSet()

    // By term. One that cannot be read says nothing of any term, and its readers take it as none.
    private fun readObjectOrDelete(file: File): JsonObject? {
        if (!file.isFile) return null
        return runCatching { JsonParser.parseString(file.readText()).asJsonObject }
            .onFailure { delete(file) }
            .getOrNull()
    }

    /** Whether [file] now holds none of [terms]. */
    private fun dropTerms(file: File, stored: JsonObject?, terms: List<String>): Boolean {
        if (stored == null || terms.none(stored::has)) return true
        terms.forEach(stored::remove)
        atomicWrite(file, stored.toString())
        // It reports no failure.
        return readObjectOrDelete(file)?.let { kept -> terms.none(kept::has) } != false
    }

    private fun delete(file: File) {
        runCatching { if (file.delete()) Log.i(TAG, "Dropped a course selection list kept before D03: ${file.name}") }
            .onFailure { Log.w(TAG, "Failed to delete ${file.name}: ${it.logSummary()}") }
    }
}
