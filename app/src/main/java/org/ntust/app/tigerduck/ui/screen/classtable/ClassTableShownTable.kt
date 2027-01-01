// Whose class table the page shows: the user's own, or someone else's imported from a share
// code or a pen pal's, which is read-only and shows only the terms they shared.

package org.ntust.app.tigerduck.ui.screen.classtable

import org.ntust.app.tigerduck.clubs.ClubColors
import org.ntust.app.tigerduck.clubs.SubscribedClub
import org.ntust.app.tigerduck.data.sharing.ImportedClassTables
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.shared.Course

/** What the class table page draws. */
data class ShownClassTable(
    /** Null for the user's own class table. */
    val person: ImportedPerson?,
    val semester: String,
    /** The term picker's terms, newest first: the user's, or only the ones the person shared. */
    val semesters: List<String>,
    val courses: List<Course>,
    /** Counts the switches between class tables, for the page to keep its rows in place on one. */
    val switches: Int,
    /**
     * Whether [semester] is the term clubs are drawn on: the calendar's current term, on the user's
     * class table and on a pen pal's alike, not the newest the term picker offers, which course
     * selection moves a term ahead weeks before it begins (iOS PenPalRecord.sharedClubs, 4.2.6).
     */
    val onClubTerm: Boolean = false,
    /** The user's own courses of the term withdrawn from in the second round, drawn grey; none is in [courses], and none on someone else's. */
    val withdrawn: List<Course> = emptyList(),
) {
    /** Every course the page draws, for its rows, its columns and whether it has any; the rest reads [courses]. */
    val drawnCourses: List<Course> = if (withdrawn.isEmpty()) courses else courses + withdrawn

    /** Whether the page draws [courseNo] as withdrawn from. */
    fun isWithdrawn(courseNo: String): Boolean = withdrawn.any { it.courseNo == courseNo }

    val isSomeoneElses: Boolean get() = person != null

    /**
     * A pen pal's own colors of [semester]'s courses, `0xRRGGBB` by course number, which their
     * class table is drawn in ([LocalOwnerCourseColors]); null on anyone else's, drawn in the user's.
     */
    val ownerColors: Map<String, Int>? = person?.takeIf { it.penPal != null }?.ownerColors(semester)

    /**
     * The clubs a pen pal's class table draws on [onClubTerm]: those they share, highest priority
     * first, in their colors, or the default color of a club they gave none.
     */
    val sharedClubs: List<SubscribedClub>
        get() = if (!onClubTerm) emptyList() else person?.penPal?.clubs.orEmpty().map { club ->
            SubscribedClub(club.id, club.color?.let(ClubColors::parse) ?: ClubColors.defaultColor(club.id))
        }

    /**
     * Whether the screenshot export is offered: with a course to draw, as the exported picture
     * leaves the clubs out (iOS ClassTableView.swift:143, canExportPicture).
     */
    val exportsPicture: Boolean get() = drawnCourses.isNotEmpty()

    /** False for a pen pal who shares only clubs: no term and no credits are theirs to show. */
    val hasTerms: Boolean get() = person == null || semesters.isNotEmpty()

    /**
     * Whether the page says the term has no courses. Someone else's says so whenever it is empty.
     * The user's own only once its first load has [settled] and while no fetch [isLoading]:
     * before, the list is one not read yet, and the state would flash ahead of the courses.
     */
    fun showsNoCourses(settled: Boolean, isLoading: Boolean): Boolean =
        drawnCourses.isEmpty() && (person != null || (settled && !isLoading))
}

/** Whose class table the page shows and on which term, which a switch sets together. */
internal data class DisplayedTable(val personId: String?, val semester: String?, val switches: Int)

/**
 * Someone else's class table on [displayed], or the user's own [courses] on [semester]; [semesters]
 * are the user's own terms, newest first, and [currentTerm] the calendar's, which clubs are drawn on.
 * [withdrawn] are the user's own of [semester], which no one else's class table draws.
 */
internal fun shownTableOf(
    courses: List<Course>,
    semester: String,
    semesters: List<String>,
    tables: ImportedClassTables,
    displayed: DisplayedTable,
    currentTerm: String,
    withdrawn: List<Course> = emptyList(),
): ShownClassTable {
    val person = displayed.personId?.let { id -> tables.people.firstOrNull { it.id == id } }
        ?: return ShownClassTable(null, semester, semesters, courses, displayed.switches, semester == currentTerm, withdrawn)
    // A new import of the person may have dropped the term on screen.
    val term = displayed.semester?.takeIf { it in person.semesters } ?: person.semester(nearest = displayed.semester ?: semester)
    return ShownClassTable(person, term, person.semesters, person.courses(term), displayed.switches, term == currentTerm)
}

/**
 * Where the page goes when the store shows [tables]' person: someone else's class table opens on the
 * [wanted] term, the one picked by hand last or else the current one, when they shared it and
 * otherwise on the nearest one they did, which is no pick; the user's own on its own term. Null when the page shows that class table already.
 */
internal fun nextDisplayedTable(
    displayed: DisplayedTable,
    tables: ImportedClassTables,
    wanted: String,
): DisplayedTable? {
    val person = tables.shownPerson
    if (person?.id == displayed.personId) return null
    return DisplayedTable(person?.id, person?.semester(nearest = wanted), displayed.switches + 1)
}

/**
 * Where the grid's period rows start, by period id, in the page's scrolled content, after
 * [switches] switches between class tables.
 */
data class ClassTableRowTops(val switches: Int, val tops: Map<String, Float>) {
    companion object {
        /**
         * How far a switch moved the first row at or below [visibleTop], the top of the page's
         * window onto its content, among the rows both class tables have; the last of them when
         * all are above it. Scrolling that far puts the rows back where they were on screen.
         */
        fun shift(before: ClassTableRowTops, after: ClassTableRowTops, visibleTop: Float): Float {
            val moves = before.tops.mapNotNull { (id, top) -> after.tops[id]?.let { top to it } }
            val row = moves.filter { it.first >= visibleTop }.minByOrNull { it.first }
                ?: moves.maxByOrNull { it.first }
            return row?.let { it.second - it.first } ?: 0f
        }
    }
}

/** A lookup or a save for someone else's class table that did not go through. */
enum class ImportedTableProblem { LOOKUP_FAILED, SAVE_FAILED }

/**
 * The Class Table tab's double taps: one more than [WINDOW_MS] after the last goes back to the
 * class table shown before, and quicker ones step through the list.
 */
internal class ClassTableTabDoubleTaps(private val now: () -> Long) {
    private var last: Long? = null

    /** Whether this double tap steps on to the next class table; it counts as the last one from now. */
    fun stepsOn(): Boolean {
        val time = now()
        val stepsOn = last?.let { time - it <= WINDOW_MS } == true
        last = time
        return stepsOn
    }

    companion object {
        const val WINDOW_MS = 1_500L
    }
}
