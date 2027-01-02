package org.ntust.app.tigerduck.data

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.CredentialManager
import org.ntust.app.tigerduck.data.preferences.FullResetOwed
import org.ntust.app.tigerduck.push.SyncPreferencePatches
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.sync.SyncCategory
import org.ntust.app.tigerduck.sync.SyncPolicies
import org.ntust.app.tigerduck.ui.screen.settings.REENABLE_CATEGORIES
import org.ntust.app.tigerduck.util.logSummary
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * One-shot runner for on-device data migrations.
 *
 * User settings live in three places that survive every upgrade untouched:
 *   - plain SharedPreferences ([AppPreferences]) for UI prefs & home layout
 *   - EncryptedSharedPreferences ([CredentialManager]) for NTUST / library logins
 *   - JSON files on disk ([org.ntust.app.tigerduck.data.cache.DataCache])
 *     for cached courses, assignments, calendar events, scores, etc.
 *
 * This runner handles the two cases where an upgrade can't be silent:
 *   1. Removed features leave orphaned files (e.g. the `tigerduck.db` from
 *      the now-deleted Room layer) — those get cleaned up.
 *   2. The stored version is outside what this build can migrate (corrupt
 *      credential store, user downgraded the app, old-and-unsupported
 *      layout) — [run] returns [Outcome.NeedsUserReset] and the UI is
 *      expected to show a "please re-login and reconfigure" prompt.
 *
 * [run] is called from [org.ntust.app.tigerduck.TigerDuckApp.onCreate], so
 * migrations complete before anything can read or write
 * [org.ntust.app.tigerduck.data.cache.DataCache] — including entry points that
 * never create an Activity, such as `BackgroundSyncWorker`, `BootReceiver` and
 * `WearScheduleBridge`. Running it from `AppState` alone was not enough:
 * WorkManager persists its periodic request across an upgrade and can fire
 * before the user first opens the app, so a cache-clearing step could delete
 * data a sync had just correctly rebuilt.
 *
 * One call goes before it there, on purpose: a school sign-out the last process
 * died in is finished first ([org.ntust.app.tigerduck.auth.session.SignOutPlans.finishOwedSignOut]),
 * before anything acts on the account, these steps included. Its clearing
 * touches no DataCache file; its wipe, which does, runs after [run]. So with a
 * sign-out owed, a step finds the account's at-once stores (`SchoolStores.atOnce`,
 * the credentials, the tokens) cleared already and the school's sign-in ended
 * until that wipe is done. A step writes an account's data only under
 * `sessions.school.current`, as [migrate3to4] does, which then writes nothing;
 * one that moved such data to a new place without it would bring back what the
 * sign-out cleared.
 *
 * The outcome is cached, so the later call from `AppState` — which needs it to
 * decide whether to show the reset prompt — reuses this result rather than
 * re-running the steps. `performFullReset` clears its own UI flag and re-stamps
 * the schema version, so the stale cached value cannot re-fire the prompt.
 */
@Singleton
class DataMigration @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val prefs: AppPreferences,
    private val credentials: CredentialManager,
    private val sessions: AccountSessions,
) {
    enum class Outcome {
        /** No migration needed, or all pending steps applied successfully. */
        Ok,

        /** Stored data cannot be migrated; UI must prompt the user to reset. */
        NeedsUserReset,
    }

    /**
     * Runs every pending step once per process and caches the verdict.
     *
     * Synchronous on purpose. The steady-state path is a single
     * `SharedPreferences.getInt` and an early return — file I/O happens only
     * on the one launch that actually migrates, which is the launch that must
     * not be raced.
     */
    private val outcome: Outcome by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { doRun() }

    fun run(): Outcome = outcome

    private fun doRun(): Outcome {
        // If Keystore corruption forced CredentialManager to rebuild the
        // credential store from scratch, the user's logins are gone and
        // the app is effectively logged out. Surface it so the dialog
        // fires even though SharedPreferences look fine, in every process
        // until the reset ran. No step runs and no schema is stamped until
        // then: the reset stamps it, with nothing left to migrate.
        if (credentials.wasRecreatedDueToCorruption || FullResetOwed.isOwed(context)) {
            Log.w(TAG, "Credential store was recreated; prompting for reset")
            return Outcome.NeedsUserReset
        }

        val stored = prefs.dataSchemaVersion
        if (stored > CURRENT_SCHEMA) {
            // User downgraded the app. Forward-written prefs may contain
            // keys/values this build doesn't understand.
            Log.w(TAG, "Stored schema $stored is newer than CURRENT_SCHEMA $CURRENT_SCHEMA")
            return Outcome.NeedsUserReset
        }
        if (stored < MIN_SUPPORTED_SCHEMA) {
            Log.w(TAG, "Stored schema $stored is below MIN_SUPPORTED_SCHEMA $MIN_SUPPORTED_SCHEMA")
            return Outcome.NeedsUserReset
        }

        var current = stored
        while (current < CURRENT_SCHEMA) {
            when (current) {
                0 -> migrate0to1()
                1 -> migrate1to2()
                2 -> migrate2to3()
                3 -> migrate3to4()
                4 -> migrate4to5()
                5 -> migrate5to6()
                // Not stamped with no storage left to finish it: the next launch tries again.
                6 -> if (!migrate6to7()) return Outcome.Ok
                // Nor with a copy it could not delete.
                7 -> if (!migrate7to8()) return Outcome.Ok
                8 -> migrate8to9()
                // Nor with no storage left for the marks it moves.
                9 -> if (!migrate9to10()) return Outcome.Ok
            }
            current++
            prefs.dataSchemaVersion = current
        }
        return Outcome.Ok
    }

    private fun migrate0to1() {
        // Pre-1.1.6 builds shipped a Room database that nothing read or wrote.
        // It's a few empty tables in the app's private storage — drop it so
        // the upgrade leaves no trace.
        runCatching { context.deleteDatabase("tigerduck.db") }
            .onFailure { Log.w(TAG, "Failed to delete orphaned tigerduck.db: ${it.logSummary()}") }
    }

    /**
     * v1.4.0 shipped without a keep rule for the moved `:shared.Course`
     * class, so R8 renamed its JVM fields. Any `courses_*.json` /
     * `manual_courses_*.json` / legacy `courses.json` saved by that build
     * has obfuscated keys (e.g. `{"a":"...","b":"..."}`) which v1.4.1
     * deserializes into null-field Course objects — callers then NPE the
     * first time they read `courseNo` or `displayName`.
     *
     * Detect by content rather than by file presence: if the JSON contains
     * `"courseNo"` it was written by a build with un-obfuscated field
     * names (any v1.3.x, or v1.4.1+), and we keep it. Otherwise wipe so
     * the next sync repopulates from network with the correct schema.
     * This avoids destroying v1.3.x → v1.4.1 direct upgraders' manual
     * courses, which still have the original keys on disk.
     */
    private fun migrate1to2() {
        val cacheDir = File(context.cacheDir, CACHE_SUBDIR)
        val userDataDir = File(context.filesDir, USER_DATA_SUBDIR)
        sweepCourseFiles(cacheDir) { name ->
            name == LEGACY_COURSES_FILENAME ||
                    (name.startsWith(COURSES_PREFIX) && name.endsWith(".json"))
        }
        sweepCourseFiles(userDataDir) { name ->
            name.startsWith(MANUAL_COURSES_PREFIX) && name.endsWith(".json")
        }
    }

    /**
     * Drops cached `courses_<semester>.json` files written by builds that
     * filed 選課清單 enrolments under the month heuristic instead of the term
     * the 選課 system was actually serving.
     *
     * NTUST opened 115-1 on 2026-08-20, weeks before the heuristic would have
     * rolled off 114-2. Any install that synced in that window has a
     * `courses_1142.json` holding a mix of both terms, and nothing rewrites it
     * on upgrade — the class table only refetches the semester it is showing,
     * and a non-empty cache renders as-is. See
     * [org.ntust.app.tigerduck.network.SemesterCatalog].
     *
     * Only the evictable `cacheDir` copies are dropped. Manual courses live in
     * `filesDir/manual_courses_<semester>.json`, are per-semester already, and
     * have no remote source to rebuild from — deleting those would destroy
     * courses the user typed in by hand.
     */
    private fun migrate2to3() {
        val cacheDir = File(context.cacheDir, CACHE_SUBDIR)
        deleteCourseCaches(cacheDir)
    }

    /**
     * Seeds the re-enable check's record ([AppPreferences.syncedCategories]),
     * which no earlier build kept. An install signed in at this update counts
     * as synced in every category, so switching one back on still asks the
     * question rather than let the first sync take the server's data over
     * changes made here while it was off. Signed out, a check an older build
     * left pending would wait for whoever signs in next, so it is dropped;
     * signed in, its assignments check is (see [settleReenableCheck]).
     */
    @OptIn(StartsAccountWork::class)
    private fun migrate3to4() {
        settleReenableCheck(prefs, signedIn = credentials.ntustStudentId != null, sessions.school.current)
    }

    /** See [dropStaleCoursesCheck]. */
    @OptIn(StartsAccountWork::class)
    private fun migrate4to5() {
        dropStaleCoursesCheck(prefs, sessions.school.current)
    }

    /**
     * Builds before `age_ms` kept TigerSync's clock in [LEGACY_SYNC_CLOCK_PREFS]: the last stamp
     * issued and the backend's clock last heard. Every write now sends its age, which the backend
     * stamps itself, so nothing reads them: the file goes, once. A device without it, a fresh
     * install's, has nothing to delete.
     */
    private fun migrate5to6() = deleteLegacySyncClock(context)

    /**
     * Course selection split its list on 2026-12-21: D01 lists the term in session and D03 the term
     * selection is open for (`CourseSelectionLists`). Builds before read D01 for the open term, and
     * filed the term in session's courses under it. That term's course selection answer and fetched
     * courses go, so the next fetch reads the right list and builds the term again, and a student
     * with no course picked in it yet keeps no wrong table: an empty list is no answer, which leaves
     * the term as it is. As iOS `SelectionNextTermCacheMigration`, which drops the term the
     * catalogue last gave; here the files say which term was misfiled ([MisfiledSelectionLists]).
     */
    private fun migrate6to7(): Boolean =
        MisfiledSelectionLists.drop(File(context.cacheDir, CACHE_SUBDIR), File(context.filesDir, USER_DATA_SUBDIR))

    /** See [MoodleUncheckedCopies]. */
    private fun migrate7to8(): Boolean = MoodleUncheckedCopies.purge(File(context.cacheDir, CACHE_SUBDIR), context.filesDir)

    /**
     * Since 4.2.0 everything else hangs on the class table's sync ([SyncPolicies.switchedOn]), and
     * the backend's reminder and Live Activity flags follow what this phone uploads. An earlier build
     * told the backend each switch as it stood, and the backend keeps the assignment list by them, so
     * an install with one off tells it again, colors' and names' own among them, which are gone: both
     * sync with the class table. All on means the same in every build.
     */
    private fun migrate8to9() {
        val policies = SyncPolicies(prefs)
        val allOn = SyncCategory.entries.all(policies::chooses) && prefs.syncAssignmentReminders && prefs.syncLiveActivity &&
            !prefs.removedSyncSwitchOff
        if (!allOn) SyncPreferencePatches.oweAfterUpdate(context)
    }

    /** Mark as done is gone, too close to Ignore: what was marked done is ignored. See [DoneMarksToIgnored]. */
    private fun migrate9to10(): Boolean = DoneMarksToIgnored.merge(File(context.filesDir, USER_DATA_SUBDIR))

    companion object {
        private const val TAG = "DataMigration"

        // In the companion (not an instance method) so the sentinel sweep —
        // the recovery path for the v1.4.0 upgrade crash — is unit-testable
        // against a temp directory without constructing a Context.
        internal fun sweepCourseFiles(dir: File, accept: (String) -> Boolean) {
            if (!dir.isDirectory) return
            dir.listFiles()
                ?.filter { it.isFile && accept(it.name) }
                ?.forEach { file ->
                    runCatching {
                        if (!file.readText().contains(COURSE_NO_TOKEN)) {
                            if (file.delete()) {
                                Log.i(TAG, "Wiped obfuscated v1.4.0 cache: ${file.name}")
                            }
                        }
                    }.onFailure { Log.w(TAG, "Failed to inspect ${file.name}: ${it.logSummary()}") }
                }
        }

        /**
         * Unconditionally removes every remote course cache in [dir]. Unlike
         * [sweepCourseFiles] this does not inspect content — the wrong-semester
         * payload is indistinguishable from a correct one at the file level,
         * since both carry well-formed `"courseNo":` keys. The next sync
         * rebuilds each semester from its own sources.
         */
        internal fun deleteCourseCaches(dir: File) {
            if (!dir.isDirectory) return
            dir.listFiles()
                ?.filter {
                    it.isFile && (
                        it.name == LEGACY_COURSES_FILENAME ||
                            (it.name.startsWith(COURSES_PREFIX) && it.name.endsWith(".json"))
                        )
                }
                ?.forEach { file ->
                    runCatching {
                        if (file.delete()) {
                            Log.i(TAG, "Cleared wrong-semester course cache: ${file.name}")
                        }
                    }.onFailure { Log.w(TAG, "Failed to delete ${file.name}: ${it.logSummary()}") }
                }
        }

        /** [migrate5to6]'s work, here so a test can run it: deletes [LEGACY_SYNC_CLOCK_PREFS], if any. */
        internal fun deleteLegacySyncClock(context: Context) {
            runCatching { context.deleteSharedPreferences(LEGACY_SYNC_CLOCK_PREFS) }
                .onFailure { Log.w(TAG, "Failed to delete the old sync clock: ${it.logSummary()}") }
        }

        /**
         * Drops a courses re-enable check an older build left pending. Those
         * builds went on reconciling the course list while it waited, so the
         * server's courses were applied here long ago and there is no copy
         * of this phone's left for Use Local to keep. This build holds the
         * course list while the check waits
         * (`SyncPolicy.applies`), which would freeze it
         * until the user next opened TigerSync.
         */
        internal fun dropStaleCoursesCheck(prefs: AppPreferences, signIn: SignIn) {
            val pending = prefs.school.pendingConflictCategories.get()
            if ("courses" in pending) prefs.school.pendingConflictCategories.set(pending - "courses", signIn)
        }

        /**
         * [migrate3to4]'s work, here so a test can run it: this class needs a
         * [CredentialManager], which needs the Android Keystore. An
         * assignments check left pending by a build before it (v2.3.1) is
         * dropped too: those builds went on applying the server's marks while
         * it waited, so nothing of this phone's is left to ask about, and kept
         * it would hold the marks, and the marks still waiting to go up, until
         * TigerSync was next opened. The trade-off: on the rare install where
         * no v2.3.1 sync succeeded between marks changed with sync off and
         * this update, the first sync after it takes the server's value for
         * an assignment only one side has marked, where the check would have
         * asked.
         */
        internal fun settleReenableCheck(prefs: AppPreferences, signedIn: Boolean, signIn: SignIn) {
            if (signedIn) {
                prefs.school.syncedCategories.set(REENABLE_CATEGORIES, signIn)
                prefs.school.pendingConflictCategories.set(prefs.school.pendingConflictCategories.get() - "assignments", signIn)
            } else {
                prefs.school.pendingConflictCategories.set(emptySet(), signIn)
            }
        }

        // Mirrors DataCache. Kept in sync deliberately — DataMigration must
        // run before any DataCache access, so we don't import the cache
        // class here to avoid pulling DI into the migration boot path.
        private const val CACHE_SUBDIR = "TigerDuckCache"
        private const val USER_DATA_SUBDIR = "TigerDuckData"
        private const val LEGACY_COURSES_FILENAME = "courses.json"
        private const val COURSES_PREFIX = "courses_"
        private const val MANUAL_COURSES_PREFIX = "manual_courses_"

        // Presence of this literal in the raw file means the writer used
        // un-obfuscated field names. Absence means an R8-obfuscated v1.4.0
        // writer or some other corrupt state — either way, drop it.
        // Trailing `:` anchors the match to an object key — payload
        // string values cannot legitimately contain an unescaped
        // quote+colon pair, so they can't masquerade as un-obfuscated.
        private const val COURSE_NO_TOKEN = "\"courseNo\":"

        // TigerSync's clock before `age_ms`, which [migrate5to6] deletes.
        private const val LEGACY_SYNC_CLOCK_PREFS = "tigerduck_sync_clock"

        /** Highest schema this build writes. Bump when adding a new step. */
        const val CURRENT_SCHEMA = 10

        /**
         * Lowest schema this build can migrate forward from. Anything below
         * this triggers [Outcome.NeedsUserReset]. Fresh installs come in at
         * 0 (the default), so keep this at 0 unless you intentionally want
         * to force all old installs to reset.
         */
        const val MIN_SUPPORTED_SCHEMA = 0
    }
}
