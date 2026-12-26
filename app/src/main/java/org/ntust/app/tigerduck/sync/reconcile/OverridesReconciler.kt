package org.ntust.app.tigerduck.sync.reconcile

import android.util.Log
import org.ntust.app.tigerduck.data.PendingCourseOverrides
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.preferences.AppLanguageManager
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.notification.BackgroundCourseOverrides
import org.ntust.app.tigerduck.push.BackendSyncResult
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.sync.SyncCategory
import org.ntust.app.tigerduck.sync.SyncMode
import org.ntust.app.tigerduck.sync.SyncPass
import org.ntust.app.tigerduck.sync.SyncPolicies
import org.ntust.app.tigerduck.ui.screen.home.HomeSyncState
import org.ntust.app.tigerduck.ui.screen.home.StampedMerges
import org.ntust.app.tigerduck.ui.theme.TigerDuckTheme
import org.ntust.app.tigerduck.widget.WidgetUpdater
import javax.inject.Inject

/**
 * The course colors and custom names. They always run, the first sync of an account included, but
 * not over a re-enable check still waiting for the user's answer ([SyncPass.policy]). Returns
 * whether Home's course list was loaded for them, which is what lets the pass count them as taken.
 * In the background, over the current term's cached courses ([BackgroundCourseOverrides]), as the
 * worker has no course list on screen. Each field is the snapshot's, its absence included, but
 * those this phone keeps (LWW D12, [SyncPass.holds]). Then the automatic colors the backend lacks
 * go up ([AutomaticColors]).
 */
class OverridesReconciler @Inject constructor(
    private val dataCache: DataCache,
    private val widgetUpdater: WidgetUpdater,
    private val pendingCourseOverrides: PendingCourseOverrides,
    private val syncPolicies: SyncPolicies,
    private val prefs: AppPreferences,
    private val automaticColors: AutomaticColors,
) : Reconciler {

    override suspend fun reconcile(pass: SyncPass): Boolean {
        if (pass.mode == SyncMode.BACKGROUND) return reconcileCachedTerm(pass)
        val state = pass.home
        val syncColors = pass.policy.applies(SyncCategory.COURSE_COLORS)
        val syncNames = pass.policy.applies(SyncCategory.COURSE_NAMES)
        // An empty snapshot is news too: a color or name it lacks goes (LWW D12).
        if (!(syncColors || syncNames)) return state.allCourses.value.isNotEmpty()
        if (state.allCourses.value.isEmpty()) return false
        val holds = pass.holds()
        val leaves = if (syncColors) automaticColors.beforeColors(pass.result, holds, pass.signIn) else emptySet()
        applyStamped(state, pass, holds, leaves, syncColors, syncNames)
        if (syncColors) automaticColors.afterColors(pass)
        return true
    }

    /**
     * The background worker's pass: the snapshot's colors and names over the current term's cached
     * courses ([BackgroundCourseOverrides.apply]), then the widgets, and the automatic colors go
     * up. Returns whether the pass applied the colors or names at all.
     *
     * The switches and the re-enable hold are read here, once the steps before have run, as the
     * worker always read them, not from the pass's reading: a switch turned off while the ignores
     * step waits on its requests keeps the snapshot's colors and names off the timetable and the
     * widgets. A category never synced here is Home's first sync's, which queues this phone's
     * values first (LWW D13, C2).
     */
    private suspend fun reconcileCachedTerm(pass: SyncPass): Boolean {
        val result = pass.result
        val signIn = pass.signIn
        val policy = syncPolicies.current
        val holds = pass.holds()
        val syncColors = policy.applies(SyncCategory.COURSE_COLORS) && SyncCategory.COURSE_COLORS in pass.syncedBefore
        val syncNames = policy.applies(SyncCategory.COURSE_NAMES) && SyncCategory.COURSE_NAMES in pass.syncedBefore
        if (!(syncColors || syncNames)) return false
        val leaves = if (syncColors) automaticColors.beforeColors(result, holds, signIn) else emptySet()
        val term = dataCache.currentSemesterCode()
        val applied = BackgroundCourseOverrides.apply(
            dataCache, term, syncColors, syncNames, AppLanguageManager.resolvedCourseApiLanguage(prefs.appLanguage), signIn,
            stamped(result, holds, term, leaves),
        )
        if (applied != null) widgetUpdater.requestUpdate()
        if (syncColors) automaticColors.afterColors(pass)
        return true
    }

    // The pull's merges over [term]'s courses, the override channel's waiting changes and every term's courses
    // read at each. The fields of [leaves] stay as they are here too.
    private fun stamped(result: BackendSyncResult, holds: PullHolds, term: String, leaves: Set<String>) = StampedMerges(
        result.courseOverrides, term, holds, { pendingCourseOverrides.heldFields() + leaves }, { dataCache.loadEveryTermCourses() },
        { dataCache.currentSemesterCode() to pendingCourseOverrides.catalogue() }, { dataCache.withdrawnRows.everyTerm().filterKeys { !result.clearsTerm(it) } },
    )

    /**
     * Each field the snapshot's, its absence included, but those this phone keeps (LWW D12): over
     * Home's term's courses as they stand, in one step under their lock with the names'
     * ([BackgroundCourseOverrides.apply], the background's own), so the colors are decided from
     * the list that step commits, and a pick saved meanwhile is not saved over; and the names are
     * stamped onto the courses Home and the widgets show them from. Then Home shows the list
     * written.
     */
    private suspend fun applyStamped(
        state: HomeSyncState,
        pass: SyncPass,
        holds: PullHolds,
        leaves: Set<String>,
        syncColors: Boolean,
        syncNames: Boolean,
    ) {
        val signIn = pass.signIn
        val term = dataCache.currentSemesterCode()
        val applied = BackgroundCourseOverrides.apply(
            dataCache, term, syncColors, syncNames,
            AppLanguageManager.resolvedCourseApiLanguage(prefs.appLanguage), signIn, stamped(pass.result, holds, term, leaves),
        ) ?: return
        showColors(state, applied, signIn)
    }

    // The courses [updated] as the step saved them, on Home.
    private fun showColors(state: HomeSyncState, updated: List<Course>, signIn: SignIn) {
        Log.i(TAG, "[sync-color] applying ${updated.count { c -> c.customColorHex != null }} custom colors")
        if (signIn.ifCurrent { state.allCourses.value = updated } != null) TigerDuckTheme.buildCourseColorMap(updated)
        widgetUpdater.requestUpdate()
    }

    private companion object {
        const val TAG = "HomeViewModel"
    }
}
