package org.ntust.app.tigerduck.data.model

import org.junit.Assert.assertEquals
import org.junit.Test

/** The earned and in-progress credits once grades come, as iOS `GPATrendPointTests.currentCredits` has them. */
class CurrentCreditsTest {

    private fun course(
        term: String,
        credits: Float,
        grade: String,
        status: GradeStatus = GradeStatus.GRADED,
        type: CreditType = CreditType.NORMAL,
    ) = CourseGrade(term = term, code = grade + credits, name = "", credits = credits, creditType = type, grade = grade, status = status)

    private fun pending(term: String, credits: Float) = course(term, credits, "成績未到", GradeStatus.PENDING)

    /** Earned then in progress, from 60 earned and [enrolled] in progress with 1141 the last ranked term. */
    private fun credits(enrolled: Float, vararg now: CourseGrade): List<Float> {
        val report = ScoreReport.EMPTY.copy(
            rankings = listOf(SemesterRanking("1141", RankingStats(gpa = 3.9), RankingStats(gpa = 3.9))),
            courses = listOf(course("1141", 3f, "A")) + now,
            creditSummary = CreditSummary.EMPTY.copy(
                earned = CreditBreakdown(0f, 0f, 60f), enrolled = CreditBreakdown(0f, 0f, enrolled),
            ),
        )
        return listOf(report.currentCredits.earned.total, report.currentCredits.enrolled.total)
    }

    @Test
    fun `nothing moves while every grade is pending, a picked one included`() {
        assertEquals(listOf(60f, 5f), credits(5f, pending("1142", 3f), pending("1142", 2f)))
        assertEquals(listOf(60f, 5f), credits(5f, pending("1142", 3f).copy(manualGrade = ManualGrade.A), pending("1142", 2f)))
    }

    @Test
    fun `a passed course's credits are earned, and one failed or not counted only leaves the ones in progress`() {
        val some = arrayOf(
            course("1142", 3f, "B"), course("1142", 2f, "D"),
            course("1142", 1f, "C", type = CreditType.NOT_EARNED), pending("1142", 4f),
        )
        assertEquals(listOf(63f, 4f), credits(10f, *some))
        assertEquals("already in the school's table", listOf(60f, 4f), credits(4f, *some))
        assertEquals(listOf(60f, 3f), credits(5f, course("1142", 2f, "A", type = CreditType.NOT_COUNTED), pending("1142", 3f)))
        assertEquals(listOf(62f, 0f), credits(3f, course("1142", 2f, "通過", GradeStatus.PASS_FAIL_GRADED), course("1142", 1f, "不通過", GradeStatus.PASS_FAIL_GRADED)))
        assertEquals(listOf(60f, 0f), credits(0f, course("1142", 3f, "二次退選", GradeStatus.WITHDREW)))
    }

    @Test
    fun `credits in progress below the grades' are the newest terms'`() {
        assertEquals(listOf(62f, 3f), credits(5f, course("113H", 3f, "E"), course("1142", 2f, "B"), pending("1142", 3f)))
        val afterAnUnrankedFailedSummer = arrayOf(course("114H", 3f, "E"), course("1151", 2f, "B"), pending("1151", 3f))
        assertEquals(listOf(62f, 3f), credits(5f, *afterAnUnrankedFailedSummer))
        assertEquals(listOf(62f, 3f), credits(8f, *afterAnUnrankedFailedSummer))
    }

    @Test
    fun `within a term the courses that earn none are taken first`() {
        assertEquals(listOf(61f, 0f), credits(3f, course("1142", 3f, "A"), course("1142", 2f, "E")))
    }
}
