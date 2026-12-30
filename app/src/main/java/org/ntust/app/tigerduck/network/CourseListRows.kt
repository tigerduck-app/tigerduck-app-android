// The courses on a 選課清單 page, read row by row.

package org.ntust.app.tigerduck.network

import android.util.Log

/**
 * What a 選課清單 page lists: the courses [enrolled] in, in its order, and apart from them the ones
 * [withdrawn] from in the second round (二次退選), whose rows stay on it. With no [enrolled] it is
 * no answer, as a drifted page reads the same, but its [withdrawn] still leave the term.
 * [readAtMs] is when it was read, by which an answer older than the term's kept one is refused.
 * [rooms] are the ones its timetable gives ([CourseListTimetable]).
 */
data class ListedCourses(
    val enrolled: List<String>,
    val withdrawn: Set<String> = emptySet(),
    val readAtMs: Long = System.currentTimeMillis(),
    val rooms: Map<String, Map<String, String>> = emptyMap(),
)

internal object CourseListRows {
    /** What the school puts in a cell of its own for a course withdrawn from. */
    private const val WITHDRAWN = "二次退選"

    /** A row's first cell, where a course lists its number. */
    private val FIRST_CELL = Regex("<tr>\\s*<td>\\s*([A-Z0-9]+)\\s*</td>")

    // Where a row ends: at its own end, or at the next row's or the table's when it is never closed.
    private val ROW_END = Regex("</?tr\\b|</(?:tbody|table)\\b", RegexOption.IGNORE_CASE)
    private val CELL = Regex("<td\\b", RegexOption.IGNORE_CASE)
    private val CELL_END = Regex("</td\\b", RegexOption.IGNORE_CASE)
    private val CONTROL = Regex("<(?:a|button|input)\\b", RegexOption.IGNORE_CASE)
    private val COMMENT = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
    private val TAG = Regex("<[^>]*>")
    private val SPACES = Regex("[\\s\\u00A0\\u3000]+")

    /**
     * [page]'s courses: each row's first cell that holds a course number, so a header row or the
     * credit total is left out. What the page has in a comment is not on it.
     */
    fun read(page: String): ListedCourses {
        val html = page.replace(COMMENT, "")
        val rows = FIRST_CELL.findAll(html).filter { CourseService.isCourseNo(it.groupValues[1]) }
        val (withdrawn, enrolled) = rows.partition { isWithdrawn(html, it.range) }
        logMentions(html, rows.map { it.range })
        val enrolledNos = enrolled.map { it.groupValues[1] }
        return ListedCourses(
            enrolledNos, withdrawn.map { it.groupValues[1] }.toSet() - enrolledNos.toSet(), rooms = CourseListTimetable.rooms(html),
        )
    }

    /**
     * Whether the row whose start and number are at [firstCell] has a cell that says 二次退選 and
     * nothing else. Not one that only mentions it, such as a remark that the course may not be
     * withdrawn from, nor one holding a link, a button or an input, which offers it.
     */
    private fun isWithdrawn(html: String, firstCell: IntRange): Boolean = cellsAfter(html, firstCell).any(::isNote)

    private fun isNote(cell: String): Boolean = !CONTROL.containsMatchIn(cell) && textOf(cell) == WITHDRAWN

    private fun textOf(cell: String): String = cell.replace(TAG, "").decodeHtmlEntities().replace(SPACES, "")

    /** The cells of the row whose start and number are at [firstCell], after that one, tags and all. */
    private fun cellsAfter(html: String, firstCell: IntRange): List<String> {
        val from = firstCell.last + 1
        val end = ROW_END.find(html, from)?.range?.first ?: html.length
        // Each piece begins inside its cell's own tag, which goes with the others.
        return html.substring(from, end).split(CELL).drop(1).map { "<td" + it.split(CELL_END, limit = 2).first() }
    }

    /**
     * Says in the log how many cells have the words and are not the note, as one the school wrote
     * with a date would be, whose course stays. Counts alone: a row is the student's own.
     */
    private fun logMentions(html: String, rows: Sequence<IntRange>) {
        val mentions = rows.flatMap { cellsAfter(html, it) }.filter { WITHDRAWN in textOf(it) && !isNote(it) }.toList()
        if (mentions.isEmpty()) return
        val controls = mentions.count(CONTROL::containsMatchIn)
        Log.w("CourseListRows", "${mentions.size} cells of the course list mention $WITHDRAWN but are not the note, $controls of them with a control")
    }
}
