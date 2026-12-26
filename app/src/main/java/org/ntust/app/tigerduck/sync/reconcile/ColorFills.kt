// The rules of the automatic course colors a pull sends the backend, so the student's other devices
// and pen pals show each course as this phone does. The iPhone's
// (`CourseOverridesReconciler.colorFills`, `lateMoodleColors`, `colorChoices`): every device must
// stamp a fill alike, or two of them would take turns.

package org.ntust.app.tigerduck.sync.reconcile

import org.ntust.app.tigerduck.data.MoodleColorBook
import org.ntust.app.tigerduck.push.BackendSyncResult
import org.ntust.app.tigerduck.push.CourseOverrideResult
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.sync.SyncField

/** How long after what it must beat a fill is stamped, in the clock's µs: a millisecond, as the iPhone's. */
private const val FILL_STEP_US = 1_000L

/** An automatic color to send: that of [courseNo] in [term], stamped [hlc]. */
internal data class ColorFill(val term: String, val courseNo: String, val colorHex: String, val hlc: Long) {
    val courseKey: String get() = SyncField.courseKey(term, courseNo)
}

/** A course the snapshot lists, and the color the backend holds of it, `#RRGGBB`, with its stamp. */
internal class SnapshotColor(val term: String, val courseNo: String, val moodleId: String?, val hex: String?, val hlc: Long?) {
    /** Whether [keeps] says this phone keeps its own color of the course, by the key or, from an older build's change, its Moodle id. */
    fun isHeld(keeps: (String) -> Boolean): Boolean =
        keeps(SyncField.color(SyncField.courseKey(term, courseNo))) || moodleId?.let { keeps(SyncField.color(it)) } == true
}

/** The last reset that covers [term], its own or one of every term; 0 without one. */
private fun BackendSyncResult.coveringReset(term: String): Long = maxOf(coursesResetHlc ?: 0L, termResets?.get(term) ?: 0L)

/** Whether [hlc] is no later than a fill of [term] that found no color: no device chose what it stamps. */
internal fun BackendSyncResult.isAutomatic(term: String, hlc: Long): Boolean = hlc <= coveringReset(term) + FILL_STEP_US

/** The snapshot's courses that are still listed, one the school dropped left out, each with its color. */
internal fun BackendSyncResult.courseColors(): List<SnapshotColor> =
    serverCourses.filter { !it.isDropped && it.semester.isNotBlank() }.distinctBy { it.semester to it.courseNo }.map { row ->
        val key = SyncField.courseKey(row.semester, row.courseNo)
        val override: CourseOverrideResult? = courseOverrides.find { it.courseKey == key }
            ?: courseOverrides.find { it.courseNo == row.courseNo && it.semester == row.semester }
            ?: courseOverrides.find { it.semester == null && it.moodleCourseId == row.moodleId }
        val hex = MoodleColorBook.parseHex(override?.colorHex)?.let(MoodleColorBook::formatHex)
        SnapshotColor(row.semester, row.courseNo, row.moodleId, hex, override?.colorHexHlc)
    }

/**
 * The fills of [colors]: each course this phone shows ([shown], `#RRGGBB`) in a color the backend
 * does not hold, but one it keeps for an edit ([held]), and one whose color here says nothing of
 * the backend's ([follows] false), in a term whose colors this phone takes from no snapshot. Stamped a millisecond after
 * the backend's own color, or without one after the term's reset, so the same on every device.
 */
internal fun BackendSyncResult.colorFills(
    colors: List<SnapshotColor>,
    shown: (term: String, courseNo: String) -> String?,
    held: (SnapshotColor) -> Boolean,
    follows: (SnapshotColor) -> Boolean = { true },
): List<ColorFill> = colors.mapNotNull { color ->
    val hex = shown(color.term, color.courseNo) ?: return@mapNotNull null
    if (hex == color.hex || held(color) || !follows(color)) return@mapNotNull null
    val hlc = FILL_STEP_US + if (color.hex != null) color.hlc ?: 0L else coveringReset(color.term)
    ColorFill(color.term, color.courseNo, hex, hlc).takeIf { color.hlc == null || color.hlc < hlc }
}

/** What a snapshot says of the courses a late Moodle id moved: see [lateColors]. */
internal class LateColors(val holding: Set<SnapshotColor>, val sent: Set<String>)

/**
 * Of the courses a late Moodle id moved here ([late], by [MoodleColorBook.identOf], [identOf] naming
 * a snapshot's course so): those whose color there is still another automatic one, which keep the
 * move for [colorFills] to stamp just after it, and the idents of those whose color there is the
 * move or a later choice, which need no more.
 */
internal fun BackendSyncResult.lateColors(
    colors: List<SnapshotColor>,
    late: Map<String, String>,
    identOf: (SnapshotColor) -> String?,
): LateColors {
    val holding = mutableSetOf<SnapshotColor>()
    val sent = mutableSetOf<String>()
    for (color in colors) {
        val ident = identOf(color) ?: continue
        val moved = late[ident] ?: continue
        val hlc = color.hlc.takeIf { color.hex != null } ?: continue
        if (color.hex != moved && isAutomatic(color.term, hlc)) holding += color else sent += ident
    }
    return LateColors(holding, sent)
}

/** The courses among [colors] whose color a device chose, but those [held]: a fill comes back on every pull and is no choice. */
internal fun BackendSyncResult.chosenColors(colors: List<SnapshotColor>, held: (SnapshotColor) -> Boolean): List<SnapshotColor> =
    colors.filter { it.hex != null && it.hlc != null && !isAutomatic(it.term, it.hlc) && !held(it) }

/** [course]'s name in a snapshot's term and number, for finding it among [SnapshotColor]s. */
internal fun Map<String, List<Course>>.courseOf(color: SnapshotColor): Course? = this[color.term]?.find { it.courseNo == color.courseNo }
