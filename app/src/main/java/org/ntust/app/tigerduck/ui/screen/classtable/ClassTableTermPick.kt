// Which term the user's own class table shows, as iOS 4.2.6 (tigerduck-app#1200, #1202): the
// backend calendar's current term, the one that began last, as the backend's current_term_code
// ([CourseService.currentSemesterCode]), unless the user picked another. Course selection's terms
// only fill the picker: it opens the next term weeks before the current one ends, and its newest
// term once held the table, and the clubs with it, a term ahead.

package org.ntust.app.tigerduck.ui.screen.classtable

import org.ntust.app.tigerduck.shared.time.AcademicTerm

internal object ClassTableTermPick {

    /**
     * The term the table opens on: the stored [pick], else the [current] term. One picked on someone
     * else's class table may be none of course selection's [catalogue]; the nearest one opens then.
     */
    fun opening(pick: String?, current: String, catalogue: List<String>): String =
        pick?.let { AcademicTerm.nearest(it, catalogue + current) } ?: current

    /**
     * What a pick of [semester] stores, at a pick and again at each reload: none for the
     * [confirmed] term, the calendar's current term once it has begun
     * ([CourseService.confirmedSemesterCode]), so the table moves on with the calendar as that term
     * ends. A pick stays while only the month estimate names the term, or every term the calendar
     * lists is still to come, when [confirmed] is null. A pick of the term already on screen is
     * stored too, as on iOS.
     */
    fun stored(semester: String?, confirmed: String?): String? = semester?.takeUnless { it == confirmed }

    /** The term the table moves to, [opening]'s; null while the table is on it ([shown]). */
    fun follow(pick: String?, current: String, catalogue: List<String>, shown: String): String? =
        opening(pick, current, catalogue).takeIf { it != shown }

    /**
     * The picker's terms: course selection's [catalogue], newest first, with the [current] term and
     * the one [shown] sorted in when the catalogue lacks them, a term it does not list yet or lists no
     * more. The current term stays while another is picked, so the table can go back
     * to it; a picker whose value is none of its options shows blank.
     */
    fun options(catalogue: List<String>, current: String, shown: String): List<String> {
        val missing = listOf(current, shown).distinct().filter { it !in catalogue }
        return if (missing.isEmpty()) catalogue else (catalogue + missing).sortedWith(AcademicTerm.newestFirstStable)
    }
}
