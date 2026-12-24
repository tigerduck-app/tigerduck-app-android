package org.ntust.app.tigerduck.ui.screen.home

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.data.UnsentMarks
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.shared.account.SignIn

/**
 * Home's one path for an assignment's own mark, 已忽略: the user's taps, from a swipe or the row's
 * menu (tigerduck-app-android#930).
 *
 * A submitted assignment takes none, whatever offers it. A mark it still holds, from
 * before Moodle saw the hand-in or from another device, stays stored, as iOS keeps it: Home only
 * stops showing it, and a tap may still clear it.
 *
 * The UI updates before the PATCH goes out and is never rolled back if it fails: the id stays in
 * this device's cache ([saves]), [UnsentMarks] keeps it ([send]), and the next sync keeps this
 * device's value for it and sends it again, which is a better outcome than a row that silently
 * springs back under the user's finger. [pending] holds the id while its send is under way, so a
 * sync in flight keeps it as Home shows it.
 */
internal class HomeMarkWrites(
    private val ignored: MutableStateFlow<Set<String>>,
    private val pending: MutableSet<String>,
    /** Home's saves of each mark onto the marks as stored, in the order made. */
    private val saves: SendChannel<Triple<String, String, SignIn>>,
    /** [UnsentMarks.send]: kept on disk until the backend has it, a failure logged there. */
    private val send: suspend (id: String, status: String, signIn: SignIn) -> Unit,
    private val scope: CoroutineScope,
    /** Told of each write, which may change which assignments the reminders are for. */
    private val afterWrite: () -> Unit,
) {

    /**
     * Ignores [assignment], or stops ignoring it when it is; never ignores one Moodle reports
     * submitted. [assignment] is Home's latest.
     */
    fun toggle(assignment: Assignment, signIn: SignIn) {
        val id = assignment.assignmentId
        when {
            id in ignored.value -> write(id, AssignmentOverrideReconciler.STATUS_NONE, signIn)
            !assignment.isCompleted -> write(id, AssignmentOverrideReconciler.STATUS_IGNORED, signIn)
        }
    }

    private fun write(id: String, status: String, signIn: SignIn) {
        ignored.update { AssignmentOverrideReconciler.withStatus(it, id, status) }
        saves.trySend(Triple(id, status, signIn))
        afterWrite()
        pending.add(id)
        scope.launch {
            try {
                send(id, status, signIn)
            } finally {
                // Always release the in-flight lock: from here on a PATCH
                // that failed is protected by UnsentMarks, which lets the id
                // go once the server has it, so it is not pinned for ever.
                pending.remove(id)
            }
        }
    }
}
