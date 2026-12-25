package org.ntust.app.tigerduck.sync.reconcile

import android.util.Log
import org.ntust.app.tigerduck.data.CourseTombstoneKeys
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.shared.account.SignIn

/**
 * The course hides, each legacy bare one pinned to the terms of [semesters] whose cached courses
 * carry its number, and written so under the hides' lock ([DataCache.pinLegacyCourseHides],
 * [CourseTombstoneKeys.migrateLegacyEntries]). A bare hide, from a build before hides had terms,
 * hides its number in every term, so the per-term reconcile would keep flip-flopping it: one term
 * un-hides on the server's say-so and clears it for all the others. One no such term's courses
 * carry stays bare, still hidden everywhere, rather than guessed at.
 *
 * The course list's own ([RosterReconciler]). A hide queued to go up before it in the same pass
 * ([LocalChoices]) is read by the same rule ([scopedHides]).
 */
internal suspend fun DataCache.pinnedLegacyHides(semesters: Collection<String>, signIn: SignIn): Set<String> {
    val stored = loadDeletedCourseNos()
    if (stored.none { ':' !in it }) return stored
    val rosters = semesters.associateWith { semester -> loadCourses(semester).map { it.courseNo }.toSet() }
    // Under the hides lock: a bare one lifted while the rosters were read stays lifted.
    val migrated = pinLegacyCourseHides(stored, rosters, signIn)
    val before = stored.count { ':' !in it }
    val bare = migrated.count { ':' !in it }
    if (bare < before) Log.i(TAG, "[Sync] pinned ${before - bare} legacy tombstones to their terms")
    return migrated
}

/**
 * The course hides by their terms, each legacy bare one as every term here whose courses carry it
 * means it, by the rule [pinnedLegacyHides] writes: read alone, so the background worker, which
 * pins none (`CurrentTermCourses`), may too. One no term's courses carry is left out.
 */
internal suspend fun DataCache.scopedHides(): Set<String> {
    val rosters = loadEveryTermCourses().mapValues { (_, courses) -> courses.mapTo(HashSet()) { it.courseNo } }
    return CourseTombstoneKeys.migrateLegacyEntries(loadDeletedCourseNos(), rosters).filterTo(mutableSetOf()) { ':' in it }
}

private const val TAG = "HomeViewModel"
