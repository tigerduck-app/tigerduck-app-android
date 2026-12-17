package org.ntust.app.tigerduck.sync.reconcile

import org.ntust.app.tigerduck.data.CourseIgnoreSync
import org.ntust.app.tigerduck.sync.SyncCategory
import org.ntust.app.tigerduck.sync.SyncMode
import org.ntust.app.tigerduck.sync.SyncPass
import javax.inject.Inject

/**
 * The courses whose assignments are ignored: [CourseIgnoreSync.applySnapshot], course by course
 * but those this phone keeps ([SyncPass.holds], LWW D12). Home and the class table show what it
 * wrote as they read the file again on its write, with their own taps still on their way on top
 * (`IgnoredCourseEdits`), so a tap made while it ran is not taken back.
 */
class IgnoresReconciler @Inject constructor(private val courseIgnoreSync: CourseIgnoreSync) : Reconciler {

    override suspend fun reconcile(pass: SyncPass): Boolean {
        val holds = pass.holds()
        // A never-synced category's first sync is Home's, which queues this phone's values first (LWW D13, C2).
        if (pass.mode == SyncMode.BACKGROUND && SyncCategory.ASSIGNMENTS !in pass.syncedBefore) return false
        return courseIgnoreSync.applySnapshot(pass.result, pass.signIn, holds::keeps) != null
    }
}
