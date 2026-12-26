package org.ntust.app.tigerduck.ui.screen.settings

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.data.CourseIgnoreSync
import org.ntust.app.tigerduck.data.MoodleColorBook
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.network.SemesterCatalog
import org.ntust.app.tigerduck.push.BackendSyncResult
import org.ntust.app.tigerduck.push.CourseOverrideResult
import org.ntust.app.tigerduck.push.SyncApiClient
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.sync.SyncCategory
import org.ntust.app.tigerduck.sync.reconcile.LocalChoices
import org.ntust.app.tigerduck.sync.reconcile.holdsMarks
import org.ntust.app.tigerduck.ui.screen.classtable.CourseColorPick
import org.ntust.app.tigerduck.ui.screen.home.LocalEdits
import org.ntust.app.tigerduck.util.logSummary
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Whether the re-enable check is owed a run that no Settings screen asked
 * for: no check has given a verdict in this process, or the last one failed
 * or had its result dropped. Until a verdict, the categories it holds wait,
 * the course ignores among them, which the server goes on reminding about.
 */
internal class OwedReenableCheck {
    @Volatile
    private var owed = true
    private val running = AtomicInteger()

    /** Whether to run it now: owed, something [pending], sync on, and no check running. */
    fun due(pending: Set<String>, syncOn: Boolean): Boolean =
        syncOn && pending.isNotEmpty() && owed && running.get() == 0

    fun started() {
        running.incrementAndGet()
    }

    /** A check ended, with a verdict (a difference found, or none) or without one. */
    fun ended(verdict: Boolean) {
        owed = !verdict
        running.decrementAndGet()
    }
}

/**
 * The re-enable check: after a sync category is switched back on, compare
 * this phone's copy of its data with the server's, and either let the
 * category go (no difference) or ask Use Server or Use Local
 * ([SettingsViewModel.ReenableConflict]). Every Settings screen runs it as it
 * opens; a full sync or a revision poll that reaches the server runs it again
 * when it is owed ([runIfOwed]), so a check that failed offline does not hold
 * the categories until the next Settings visit. A difference found then is
 * asked about at that visit. As iOS (tigerduck-app/tigerduck-app#368).
 */
@Singleton
class ReenableCheck @Inject constructor(
    private val prefs: AppPreferences,
    private val syncApiClient: SyncApiClient,
    private val dataCache: DataCache,
    private val semesterCatalog: SemesterCatalog,
    private val courseIgnoreSync: CourseIgnoreSync,
    private val authService: AuthService,
    private val sessions: AccountSessions,
    @param:ApplicationScope private val appScope: CoroutineScope,
    @param:ApplicationContext private val context: Context,
    /** This phone's choices, queued before a check lets their category go; none only in a test that leaves it out. */
    private val choices: LocalChoices? = null,
    /** Where Home hears of a full sync asked for; none only in a test that leaves it out. */
    private val localEdits: LocalEdits? = null,
) {
    /** The answers being applied, which every Settings screen's view model shares. */
    internal val resolutions = ReenableResolutions()

    private val owed = OwedReenableCheck()

    /** After a full sync or a revision poll reached the server: runs the check if it is owed. */
    fun runIfOwed() {
        if (!owed.due(prefs.school.pendingConflictCategories.get(), prefs.cloudSyncEnabled)) return
        Log.i(TAG, "[reenable] running the owed check")
        // Not while an answer is applied: that one settles the hold itself,
        // and a Settings screen's check waiting for it must stay the one
        // that runs after it.
        val _ = check(waitForAnswers = false) { /* asked at the next Settings visit, whose check finds it again */ }
    }

    /**
     * Something syncs again: takes and sends it now. The backend may hold nothing of the student any
     * more, and shows pen pals an empty class table until this phone uploads its courses.
     */
    fun askFullSync() {
        localEdits?.askFullSync()
    }

    /**
     * After a sync switch turned something on: [check], which asks for the full sync once nothing is
     * held, or the full sync itself with nothing to check, as before the category's first sync here.
     */
    fun switchedOn(onConflict: (SettingsViewModel.ReenableConflict) -> Unit) {
        if (!check(onConflict = onConflict)) askFullSync()
    }

    /**
     * Runs the check over the categories pending now, handing a difference to
     * [onConflict]. On the application scope: a check cut short by leaving
     * Settings would keep "assignments" pending, and the marks held, until
     * TigerSync is opened again. On Main, like the view models' work. False when nothing is pending.
     */
    @OptIn(StartsAccountWork::class)
    fun check(waitForAnswers: Boolean = true, onConflict: (SettingsViewModel.ReenableConflict) -> Unit): Boolean {
        val pending = prefs.school.pendingConflictCategories.get()
        if (pending.isEmpty()) {
            Log.d(TAG, "[reenable] checkPendingConflicts skip: pending is empty")
            return false
        }
        val token = resolutions.checkStarting(waits = waitForAnswers) { val _ = check(onConflict = onConflict) } ?: return true
        Log.i(TAG, "[reenable] checkPendingConflicts start: pending=$pending")
        val signIn = sessions.school.current
        owed.started()
        appScope.launch(Dispatchers.Main) {
            var verdict = false
            try {
                val result = syncApiClient.fetchFullSync(signIn)
                val diffs = differences(pending, result)
                Log.i(TAG, "[reenable] result: ${diffs.size} diffs → ${if (diffs.isEmpty()) "no conflict" else "SHOW POPUP"}")
                // An answer given since this check began changed what it
                // compared, and settles the pending set itself. After a
                // sign-out the result is the departed account's.
                val stillApplies = resolutions.isCurrent(token) && signIn.isCurrent
                if (!stillApplies) return@launch
                // Before the hold goes, and before a fetch's upload makes a row for each course with
                // none of its choices: what the server lacks is no clear of it (LocalChoices).
                if (diffs.isEmpty()) queueChoices(pending, result, signIn) else queueUnstored(pending, result, signIn)
                if (!resolutions.isCurrent(token) || !signIn.isCurrent) return@launch
                verdict = true
                if (diffs.isNotEmpty()) {
                    onConflict(
                        SettingsViewModel.ReenableConflict(
                            categories = pending.toList(),
                            description = diffs.joinToString("\n"),
                            checked = result,
                        )
                    )
                } else {
                    // Only what this check compared: one started later may
                    // still hold "assignments" for its own dialog.
                    prefs.school.pendingConflictCategories.set(prefs.school.pendingConflictCategories.get() - pending, signIn)
                    // The course ignores it held go out now, not at the next sync.
                    if ("assignments" in pending) courseIgnoreSync.retryPending(signIn)
                    askFullSync()
                }
            } catch (e: Exception) {
                Log.e(TAG, "[reenable] checkPendingConflicts FAILED — pending kept for retry: ${e.logSummary()}")
            } finally {
                owed.ended(verdict)
            }
        }
        return true
    }

    /** Queues this phone's choices of [categories] as the oldest, over [server]'s: each fills what the server lacks, and no more. */
    internal suspend fun queueChoices(categories: Collection<String>, server: BackendSyncResult, signIn: SignIn) {
        for (category in SyncCategory.of(categories.toSet())) choices?.queue(category, server, signIn)
    }

    // The same, of only what [server] holds nothing about, for a question whose answer decides the rest.
    private suspend fun queueUnstored(categories: Collection<String>, server: BackendSyncResult, signIn: SignIn) {
        for (category in SyncCategory.of(categories.toSet())) choices?.queueUnstored(category, server, signIn)
    }

    /** The differences [result] shows in the [pending] categories, as the dialog words them. */
    private suspend fun differences(pending: Set<String>, result: BackendSyncResult): List<String> {
        val diffs = mutableListOf<String>()

        if ("courses" in pending) {
            // Every term Use Local acts on: the server's and the
            // catalogue's — see courseListDifference.
            val terms = (result.serverCourses.map { it.semester } + semesterCatalog.availableSemesters())
                .filterTo(sortedSetOf()) { it.isNotBlank() }
            val cached = terms.associateWith { term -> dataCache.loadCourses(term).map { it.courseNo } }
            val diff = courseListDifference(result.serverCourses, cached, dataCache.loadDeletedCourseNos())
            val localOnly = diff.localOnly
            val serverOnly = diff.serverOnly
            Log.i(TAG, "[reenable] courses: terms=${terms.size} localOnly=$localOnly serverOnly=$serverOnly")
            if (diff.differs) {
                diffs.add(when {
                    localOnly > 0 && serverOnly > 0 -> context.getString(R.string.sync_conflict_reenable_courses, localOnly.toString(), serverOnly.toString())
                    localOnly > 0 -> context.getString(R.string.sync_conflict_reenable_courses_local_only, localOnly.toString())
                    else -> context.getString(R.string.sync_conflict_reenable_courses_server_only, serverOnly.toString())
                })
            } else {
                Log.i(TAG, "[reenable] courses MATCH — no conflict")
            }
        }

        if ("course_colors" in pending) {
            // As this phone shows them, the automatic ones too: the backend holds those as well. Of its
            // term alone, whose colors a pull takes; another's say nothing here.
            MoodleColorBook.shared.ensureLoaded()
            val localColors = CourseColorPick.shownHexes(dataCache.loadCourses())
            val term = dataCache.currentSemesterCode()
            var colorMismatches = 0
            for (override in result.courseOverrides) {
                if (override.semester != null && override.semester != term) continue
                val courseNo = override.courseNo ?: continue
                val serverHex = override.colorHex?.uppercase() ?: continue
                val localHex = localColors[courseNo]
                if (localHex != serverHex) {
                    colorMismatches++
                    Log.d(TAG, "[reenable] color mismatch: $courseNo local=$localHex server=$serverHex")
                }
            }
            Log.i(TAG, "[reenable] colors: ${if (colorMismatches == 0) "MATCH" else "DIFFER ($colorMismatches)"}")
            if (colorMismatches > 0) {
                diffs.add(context.getString(R.string.sync_conflict_reenable_colors_differ))
            }
        }

        if ("course_names" in pending) {
            val nameMismatches = courseNameMismatches(
                dataCache.loadCourseCustomNames(), result.courseOverrides, unstored = dataCache.numbersUnstored(result),
            )
            Log.i(TAG, "[reenable] names: ${if (nameMismatches == 0) "MATCH" else "DIFFER ($nameMismatches)"}")
            if (nameMismatches > 0) {
                diffs.add(context.getString(R.string.sync_conflict_reenable_names_differ))
            }
        }

        if ("assignments" in pending) {
            val localIgnored = dataCache.loadIgnoredAssignments()
            val ignoredMatch = localIgnored == result.ignoredIds || !result.holdsMarks
            // Course ignores follow course sync too, so with it off there is nothing to compare.
            val coursesMatch = !prefs.syncCourses || courseIgnoreSync.agreesWith(result)
            Log.i(TAG, "[reenable] assignments: localIgnored=${localIgnored.size} serverIgnored=${result.ignoredIds.size} match=$ignoredMatch | ignoredCourses match=$coursesMatch")
            if (!ignoredMatch || !coursesMatch) {
                diffs.add(context.getString(R.string.sync_conflict_reenable_assignments_differ))
            }
        }
        return diffs
    }

    private companion object {
        const val TAG = "SyncReenable"
    }
}

/**
 * How many courses' names differ between [localNames] and the server's [overrides].
 * A name the server holds as "" was cleared, so it counts as none. A course of [unstored], whose
 * terms the server holds nothing of, has none there to differ from.
 */
internal fun courseNameMismatches(
    localNames: Map<String, Map<String, String>>,
    overrides: List<CourseOverrideResult>,
    unstored: Set<String> = emptySet(),
): Int {
    var mismatches = 0
    val serverNosWithNames = mutableSetOf<String>()
    for (override in overrides) {
        val courseNo = override.courseNo ?: continue
        val serverNames = override.customNames.filterValues { it.isNotEmpty() }
        if (serverNames.isEmpty()) continue
        serverNosWithNames.add(courseNo)
        if ((localNames[courseNo] ?: emptyMap()) != serverNames) {
            mismatches++
            Log.d("SyncReenable", "[reenable] name mismatch: $courseNo local=${localNames[courseNo]} server=$serverNames")
        }
    }
    for ((courseNo, locales) in localNames) {
        if (locales.isNotEmpty() && courseNo !in serverNosWithNames && courseNo !in unstored) {
            mismatches++
            Log.d("SyncReenable", "[reenable] name mismatch: $courseNo local=$locales server=default")
        }
    }
    return mismatches
}
