package org.ntust.app.tigerduck.network

import org.ntust.app.tigerduck.academic.AcademicCalendar
import org.ntust.app.tigerduck.shared.time.AcademicTerm
import org.ntust.app.tigerduck.shared.time.TaipeiClock
import java.time.LocalDate

/**
 * Semester-code arithmetic, split out of [CourseService] so [SemesterCatalog]
 * can reach it without a Hilt dependency cycle (CourseService already depends
 * on the catalogue's attribution).
 *
 * A code is `<ROC year><term>`, e.g. `1151` = 115 學年度第 1 學期. The
 * catalogue also publishes 暑期 terms as `114H`, which this arithmetic
 * deliberately cannot produce — see [previous].
 */
object SemesterCodes {

    /**
     * The month-based guess [CourseService.currentSemesterCode] used before it
     * was pinned to a constant. Kept as the last-resort
     * fallback for [SemesterCatalog] when the endpoint is unreachable on a
     * fresh install.
     *
     * Inherently lags: NTUST publishes a term weeks before the month rolls
     * over, which is the whole reason the pin and the catalogue exist.
     *
     * For Taipei's day [on], by default today on the app's clock, so the
     * debug clock moves it as it moves the calendar's term (iOS 36916942).
     */
    fun heuristic(on: LocalDate = TaipeiClock.today()): String {
        // A LocalDate is ISO, so a phone set to the ROC calendar cannot shift the year.
        val year = on.year
        val month = on.monthValue
        val rocYear = year - 1911
        // As iOS AcademicTerm.estimated: the academic year starts on 1 August.
        return when (month) {
            in 2..7 -> "${rocYear - 1}2"   // Spring semester
            in 8..12 -> "${rocYear}1"       // Fall semester, from August
            else -> "${rocYear - 1}1"       // January: still in prior fall semester
        }
    }

    /**
     * The term the calendar puts [date] in: the one most recently begun, or the month guess
     * ([heuristic]) while no calendar is known. The one rule for "the current term", so the
     * course cache and the course service cannot disagree about it.
     */
    fun termOn(calendar: AcademicCalendar, date: LocalDate): String =
        calendar.currentTerm(date)?.code ?: heuristic(date)

    /**
     * The term before [code], or [code] itself when it isn't a regular term.
     *
     * Returning the input unchanged for 暑期 (`114H`) or malformed codes lets
     * [walkBack] dedupe the repeat away rather than emit garbage — the walk is
     * only ever a pre-catalogue fallback, so a short list beats a wrong one.
     */
    fun previous(code: String): String = AcademicTerm.parse(code)?.previous()?.code ?: code

    /** [count] terms ending at [from], newest first, with repeats dropped. */
    fun walkBack(from: String, count: Int): List<String> {
        val result = LinkedHashSet<String>()
        var code = from
        repeat(count) {
            if (!result.add(code)) return result.toList()
            code = previous(code)
        }
        return result.toList()
    }
}
