package org.ntust.app.tigerduck.data.model

/**
 * NTUST 等第積分 — 學生學業成績作業要點 附表一, the column for students
 * admitted from 105 學年度 on (A+ = 4.3). Transcripts have carried letter
 * grades since 100 學年度; the percentage bands below are the same table's
 * 百分制分數區間, for the odd numeric entry.
 *
 * Kept in lockstep with iOS `NTUSTGradePoints`. Both compute the estimate a
 * student sees before the school posts their ranking, so a table changed on
 * one side alone shows the same person two different GPAs for the same
 * transcript.
 *
 * Students admitted 100–104 had A+ = 4.0. They have long graduated; if one
 * ever turns up, key the table off the year in their student id.
 */
object NtustGradePoints {

    /** One letter of the scale: its [points], and the [scores] out of 100 it stands for. */
    data class Band(val letter: String, val points: Double, val scores: IntRange)

    const val HIGHEST = 4.3

    /** The whole scale, highest first. */
    val bands = listOf(
        Band("A+", HIGHEST, 90..100), Band("A", 4.0, 85..89), Band("A-", 3.7, 80..84),
        Band("B+", 3.3, 77..79), Band("B", 3.0, 73..76), Band("B-", 2.7, 70..72),
        Band("C+", 2.3, 67..69), Band("C", 2.0, 63..66), Band("C-", 1.7, 60..62),
        Band("D", 1.0, 50..59), Band("E", 0.0, 1..49), Band("X", 0.0, 0..0),
    )

    /**
     * Grade points for a transcript grade cell, or null when the cell is not
     * a grade at all — pass/fail (通過), 成績未到, or empty.
     */
    fun pointsForGrade(raw: String): Double? {
        val grade = foldFullwidth(raw.trim()).uppercase()
        bands.firstOrNull { it.letter == grade }?.let { return it.points }
        val score = grade.toDoubleOrNull() ?: return null
        return bands.firstOrNull { score >= it.scores.first }?.points ?: 0.0
    }

    /**
     * Credit-weighted average over the courses that already carry a grade,
     * the school's or one the student picked ([CourseGrade.manualGrade]);
     * null while nothing in [courses] is gradable yet. Pass/fail, exempted,
     * withdrawn and other pending rows earn no grade points and drop out — which
     * is what lets the estimate exist at all, since a term in progress is
     * mostly those.
     *
     * Every graded course counts, 不計入 credits included: the school's
     * inclusion rule is unpublished. Adjust here if the official figure ever
     * turns out to disagree.
     */
    fun gpaOf(courses: List<CourseGrade>): Double? {
        var weighted = 0.0
        var credits = 0.0
        for (course in courses) {
            val grade = if (course.status == GradeStatus.GRADED) course.grade else course.manualGrade?.raw ?: continue
            val credit = course.credits ?: continue
            if (credit <= 0) continue
            val points = pointsForGrade(grade) ?: continue
            weighted += points * credit
            credits += credit.toDouble()
        }
        return if (credits > 0) weighted / credits else null
    }

    /**
     * Fold the full-width forms some exports carry ("Ｂ＋") onto ASCII so
     * they match the table above. U+FF01–U+FF5E sit a fixed 0xFEE0 above
     * their ASCII counterparts.
     */
    private fun foldFullwidth(text: String): String = text.map { char ->
        if (char in '！'..'～') (char.code - 0xFEE0).toChar() else char
    }.joinToString("")
}
