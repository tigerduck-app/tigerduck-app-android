package org.ntust.app.tigerduck.ui.screen.home

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.data.UnsentMarks
import org.ntust.app.tigerduck.data.cache.AssignmentMarks
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.shared.account.SignIn

/**
 * Home's one path for an assignment's own mark, 已忽略 or 標示為完成: the user's taps, and the
 * clearing a submission makes (tigerduck-app-android#930), so the backend hears of both alike.
 *
 * The two marks are mutually exclusive, so setting either clears the other: the later action
 * wins. A submitted assignment takes neither, whatever offers it; a mark it still holds, from
 * before Moodle saw the hand-in or from another device, is cleared ([clearSubmitted]).
 *
 * The UI updates before the PATCH goes out and is never rolled back if it fails: the id stays in
 * this device's cache ([saves]), [UnsentMarks] keeps it ([send]), and the next sync keeps this
 * device's value for it and sends it again, which is a better outcome than a row that silently
 * springs back under the user's finger. [pending] holds the id while its send is under way, so a
 * sync in flight keeps it as Home shows it.
 */
internal class HomeMarkWrites(
    private val ignored: MutableStateFlow<Set<String>>,
    private val completed: MutableStateFlow<Set<String>>,
    private val pending: MutableSet<String>,
    /** Home's saves of each mark onto the marks as stored, in the order made. */
    private val saves: SendChannel<Triple<String, String, SignIn>>,
    /** [UnsentMarks.send]: kept on disk until the backend has it, a failure logged there. */
    private val send: suspend (id: String, status: String, signIn: SignIn) -> Unit,
    private val scope: CoroutineScope,
    /** Told of each write, and whether it may change which assignments the reminders are for. */
    private val afterWrite: (rearm: Boolean) -> Unit,
) {

    /**
     * Turns [assignment]'s [status] mark on, clearing the other one, or off when it is the mark the
     * assignment holds; never on for one Moodle reports submitted. [assignment] is Home's latest.
     */
    fun toggle(assignment: Assignment, status: String, signIn: SignIn) {
        val id = assignment.assignmentId
        val held = AssignmentOverrideReconciler.statusIn(AssignmentMarks(ignored.value, completed.value), id)
        when {
            held == status -> write(id, AssignmentOverrideReconciler.STATUS_NONE, signIn, rearm = true)
            !assignment.isCompleted -> write(id, status, signIn, rearm = true)
        }
    }

    /**
     * Clears the own marks of [ids], each an assignment Moodle reports submitted ([marksToClear]),
     * as a tap clearing them would. Their reminders stay as they are: a submitted assignment has none.
     */
    fun clearSubmitted(ids: Set<String>, signIn: SignIn) {
        ids.forEach { write(it, AssignmentOverrideReconciler.STATUS_NONE, signIn, rearm = false) }
    }

    private fun write(id: String, status: String, signIn: SignIn, rearm: Boolean) {
        ignored.update { if (status == AssignmentOverrideReconciler.STATUS_IGNORED) it + id else it - id }
        completed.update { if (status == AssignmentOverrideReconciler.STATUS_COMPLETED) it + id else it - id }
        saves.trySend(Triple(id, status, signIn))
        afterWrite(rearm)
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

    companion object {
        /** The assignments of [all] Moodle reports submitted that still hold a mark of their own. */
        fun marksToClear(all: List<Assignment>, ignored: Set<String>, completed: Set<String>): Set<String> =
            all.asSequence()
                .filter { it.isCompleted && (it.assignmentId in ignored || it.assignmentId in completed) }
                .mapTo(LinkedHashSet()) { it.assignmentId }
    }
}
