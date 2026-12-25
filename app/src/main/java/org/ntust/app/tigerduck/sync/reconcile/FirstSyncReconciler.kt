package org.ntust.app.tigerduck.sync.reconcile

import org.ntust.app.tigerduck.data.CourseIgnoreSync
import org.ntust.app.tigerduck.data.PendingCourseDeletes
import org.ntust.app.tigerduck.data.PendingCourseOverrides
import org.ntust.app.tigerduck.data.UnsentMarks
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.sync.DeviceClocks
import org.ntust.app.tigerduck.sync.SyncCategory
import org.ntust.app.tigerduck.sync.SyncMode
import org.ntust.app.tigerduck.sync.SyncPass
import javax.inject.Inject

/**
 * A category's first sync (LWW D13, `tigersync-merge`, "Existing device data counts as oldest"),
 * first of the steps, before any reads what waits.
 *
 * - A category this account has synced here before ([SyncPass.syncedBefore]) sends nothing it
 *   holds unstamped: its values are a copy of the server's, and the snapshot replaces them (D12).
 *   But where the backend holds nothing at all, having dropped it once no device synced it, its
 *   silence is no clear: this phone's choices there are queued again ([LocalChoices.queueUnstored]).
 * - A category it never synced, which the pass applies, queues each local value as the oldest
 *   there is ([LocalChoices.queue]), which fills only a field the backend holds no stamp for: the
 *   marks and the ignored courses, the custom colors and names, and the course list's hides (X8).
 *   The pull then keeps them as queued, and the outbox sends them. The background's pass leaves
 *   it to Home's (C2).
 * - Course membership's adds go as they always went: queued, or named in the roster upload's
 *   `adds` with their time or 0 (X9).
 *
 * Returns false: it takes nothing from the snapshot.
 */
class FirstSyncReconciler @Inject constructor(
    dataCache: DataCache,
    unsentMarks: UnsentMarks,
    courseIgnoreSync: CourseIgnoreSync,
    pendingCourseOverrides: PendingCourseOverrides,
    pendingCourseDeletes: PendingCourseDeletes,
    prefs: AppPreferences? = null,
    clocks: DeviceClocks = DeviceClocks.WALL,
) : Reconciler {
    private val choices = LocalChoices(dataCache, unsentMarks, courseIgnoreSync, pendingCourseOverrides, pendingCourseDeletes, prefs, clocks)

    override suspend fun reconcile(pass: SyncPass): Boolean {
        for (category in SyncCategory.entries) {
            if (!pass.policy.applies(category) || !pass.signIn.isCurrent) continue
            when {
                category in pass.syncedBefore -> choices.queueUnstored(category, pass.result, pass.signIn)
                pass.mode == SyncMode.FOREGROUND -> choices.queue(category, pass.result, pass.signIn)
            }
        }
        return false
    }
}
