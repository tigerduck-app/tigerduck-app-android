// Decides what this device's assignment overrides should be after a full
// sync, given what the server has and what this device has on disk.
//
// An "override" is the user saying something about an assignment that Moodle
// does not know: 已忽略 (ignored). It is a per-device gesture that syncs across a
// user's devices through the backend, which settles each by its stamp (LWW D12).
// The done mark apps set before (標示為完成, `locally_completed`) reads as ignored
// (BackendSyncResult.ignoredIds), so the two never differ here.
//
// Extracted from HomeViewModel.syncOverridesFromBackend so the decisions are
// reachable without a network, a database, or a ViewModel. The rules here are
// the ones that decide whether a user's tap survives a sync, so they should
// stay pure: no I/O, no clock, no Android types.

package org.ntust.app.tigerduck.ui.screen.home

/**
 * One assignment whose local override disagrees with the server's.
 *
 * Surfaced to the user as a "keep mine / keep theirs" dialog, which is why
 * this carries display text ([kind], [label]) alongside the two statuses —
 * by the time the dialog renders, the assignment list it came from may have
 * been replaced. No pull offers one since every mark is settled by its stamp
 * (S4); the type and its dialog stay until the hold goes (Q).
 */
data class AssignmentSyncConflict(
    val id: String,
    val kind: String,
    val label: String,
    val localStatus: String,
    val serverStatus: String,
)

object AssignmentOverrideReconciler {

    /** No override recorded. Also what the server reports for an unknown id. */
    const val STATUS_NONE = "none"

    /** Ignored: hidden from the main list, and no longer reminded. */
    const val STATUS_IGNORED = "ignored"

    /** The re-enable conflict category these overrides belong to. */
    private const val REENABLE_CATEGORY = "assignments"

    /**
     * The status to send for each id when, with sync back on, the user keeps
     * this device's overrides: this device's own, then [STATUS_NONE] for an
     * id only the server marks, which the next full sync would otherwise take
     * as another device's mark and bring back. With empty server sets only
     * this device's overrides go, so Use Local falls back to the re-enable
     * check's snapshot when it cannot read the server again (see
     * `serverForUseLocal`). An id the server holds as marked done
     * ([serverDone]) is ignored there already, and nothing goes for it; see
     * `BackendSyncResult.markedDoneIds`.
     */
    fun keepLocal(
        localIgnored: Set<String>,
        serverIgnored: Set<String>,
        serverDone: Set<String>,
    ): Map<String, String> =
        (localIgnored - serverDone).associateWith { STATUS_IGNORED } +
            (serverIgnored - localIgnored).associateWith { STATUS_NONE }

    /**
     * Whether a full sync leaves this device's overrides as they are: from
     * turning the Assignments sync back on until the re-enable check finds
     * no difference or the user's answer to it has been applied. Taking the
     * server's set in that window would answer for the user.
     */
    fun isHeldForReenable(held: Set<String>): Boolean =
        REENABLE_CATEGORY in held

    /**
     * Why a full sync leaves this device's marks as they are, or null to sync
     * them. [syncsMarks] is the Assignments sync switch: with it off, the
     * marks are this device's own, as on iOS. The re-enable
     * check holds them too, while [held], the categories it holds, names
     * them; see [isHeldForReenable].
     */
    fun reasonToLeaveMarks(syncsMarks: Boolean, held: Set<String>): String? = when {
        !syncsMarks -> "Assignments sync is off"
        isHeldForReenable(held) -> "re-enable check pending"
        else -> null
    }

    /** [ignored] with [id] at [status]: in it for [STATUS_IGNORED], out of it for [STATUS_NONE]. */
    fun withStatus(ignored: Set<String>, id: String, status: String): Set<String> =
        if (status == STATUS_IGNORED) ignored + id else ignored - id

    /**
     * Each id ignored in only one of [from] and [to], at [to]'s status: what a sync's result changes
     * of the marks it read, written one assignment at a time onto the marks as they stand then.
     */
    fun changes(from: Set<String>, to: Set<String>): Map<String, String> =
        (from - to).associateWith { STATUS_NONE } + (to - from).associateWith { STATUS_IGNORED }

    /** [ignored] with each of [changes] made, but those of [held], whose mark this phone keeps as it stands. */
    fun applied(ignored: Set<String>, changes: Map<String, String>, held: Set<String>): Set<String> =
        changes.entries.fold(ignored) { ids, (id, status) -> if (id in held) ids else withStatus(ids, id, status) }
}
