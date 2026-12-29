package org.ntust.app.tigerduck.data.model

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The provisional GPA is a number the school has not published, shown next
 * to numbers it has. These pin the arithmetic and the promotion rule, so an
 * estimate can never quietly present itself as an official figure — and so
 * the table stays in step with the iOS `GPATrendTests` that mirror it.
 */
private fun course(
    term: String,
    code: String,
    credits: Float?,
    grade: String,
    status: GradeStatus = GradeStatus.GRADED,
) = CourseGrade(
    term = term,
    code = code,
    name = code,
    credits = credits,
    creditType = CreditType.NORMAL,
    grade = grade,
    status = status,
)

class NtustGradePointsTest {

    @Test
    fun `letters follow the official table`() {
        assertEquals(4.3, NtustGradePoints.pointsForGrade("A+"))
        assertEquals(2.7, NtustGradePoints.pointsForGrade(" b- "))
        assertEquals(2.3, NtustGradePoints.pointsForGrade("Ｃ＋"))
        assertEquals(0.0, NtustGradePoints.pointsForGrade("X"))
    }

    @Test
    fun `numbers fall back to the percent bands`() {
        assertEquals(4.3, NtustGradePoints.pointsForGrade("90"))
        assertEquals(3.7, NtustGradePoints.pointsForGrade("84"))
        assertEquals(1.0, NtustGradePoints.pointsForGrade("59"))
        assertEquals(0.0, NtustGradePoints.pointsForGrade("12"))
    }

    @Test
    fun `non-grades carry no points`() {
        assertNull(NtustGradePoints.pointsForGrade("通過"))
        assertNull(NtustGradePoints.pointsForGrade("成績未到"))
        assertNull(NtustGradePoints.pointsForGrade(""))
    }

    @Test
    fun `gpa is credit-weighted over graded courses only`() {
        val courses = listOf(
            course("1142", "A", credits = 3f, grade = "A+"),          // 4.3 × 3
            course("1142", "B", credits = 1f, grade = "C"),           // 2.0 × 1
            course("1142", "C", credits = 2f, grade = "成績未到", status = GradeStatus.PENDING),
            course("1142", "D", credits = 1f, grade = "通過", status = GradeStatus.PASS_FAIL_GRADED),
            course("1142", "E", credits = 0f, grade = "A"),
            course("1142", "F", credits = null, grade = "A"),
        )
        assertEquals((4.3 * 3 + 2.0) / 4, NtustGradePoints.gpaOf(courses)!!, 1e-9)
    }

    @Test
    fun `a term with nothing graded yet has no gpa at all`() {
        val pending = listOf(
            course("1142", "C", credits = 2f, grade = "成績未到", status = GradeStatus.PENDING),
        )
        assertNull(NtustGradePoints.gpaOf(pending))
    }
}

class GpaTrendPointTest {

    private val report = ScoreReport(
        student = "B11315000",
        currentTerm = "1142",
        rankings = listOf(
            SemesterRanking(
                term = "1141",
                semester = RankingStats(classRank = 3, deptRank = 10, gpa = 3.9),
                cumulative = RankingStats(classRank = 4, deptRank = 12, gpa = 3.85),
            ),
        ),
        courses = listOf(
            course("1141", "A", credits = 3f, grade = "A"),      // published row wins; math ignored
            course("1142", "B", credits = 2f, grade = "A+"),     // 4.3 × 2
            course("1142", "C", credits = 2f, grade = "B"),      // 3.0 × 2
            course("1142", "D", credits = 3f, grade = "成績未到", status = GradeStatus.PENDING),
            // Nothing graded, so this term contributes no point at all.
            course("1151", "E", credits = 3f, grade = "成績未到", status = GradeStatus.PENDING),
        ),
        creditSummary = CreditSummary.EMPTY,
    )

    @Test
    fun `published ranking wins and an unranked term gets a provisional point`() {
        val trend = GpaTrendPoint.trendFor(report)
        assertEquals(listOf("1141", "1142"), trend.map { it.term })
        assertEquals(listOf(false, true), trend.map { it.semesterIsEstimate })
        assertEquals(listOf(false, true), trend.map { it.cumulativeIsEstimate })
        assertEquals(3.9, trend[0].semester.gpa)
        assertEquals(3.65, trend[1].semester.gpa!!, 1e-9)
    }

    @Test
    fun `an estimate carries no ranks`() {
        val provisional = GpaTrendPoint.trendFor(report).first { it.semesterIsEstimate }
        assertNull(provisional.semester.classRank)
        assertNull(provisional.semester.deptRank)
    }

    @Test
    fun `the cumulative estimate spans every graded course so far`() {
        val trend = GpaTrendPoint.trendFor(report)
        // (4.0×3 + 4.3×2 + 3.0×2) / 7 — the published term's courses count
        // here even though its own point came from the school's ranking.
        assertEquals(
            (4.0 * 3 + 4.3 * 2 + 3.0 * 2) / 7,
            trend[1].cumulative.gpa!!,
            1e-9,
        )
    }

    @Test
    fun `a ranking posted without a gpa still yields an estimate`() {
        val unpublishedGpa = report.copy(
            rankings = listOf(
                SemesterRanking(
                    term = "1142",
                    semester = RankingStats(classRank = null, deptRank = null, gpa = null),
                    cumulative = RankingStats(),
                ),
            ),
        )
        val point = GpaTrendPoint.trendFor(unpublishedGpa).first { it.term == "1142" }
        assertTrue(point.semesterIsEstimate)
        assertEquals(3.65, point.semester.gpa!!, 1e-9)
    }

    private fun pending(term: String, code: String, credits: Float) =
        course(term, code, credits, grade = "成績未到", status = GradeStatus.PENDING)

    @Test
    fun `a term with every grade in and no ranking is computed, and no estimate`() {
        val point = GpaTrendPoint.trendFor(
            ScoreReport.EMPTY.copy(courses = listOf(course("1142", "B", credits = 2f, grade = "B"))),
        ).single()
        assertEquals(3.0, point.semester.gpa)
        assertEquals(3.0, point.cumulative.gpa)
        assertEquals(listOf(false, false), listOf(point.semesterIsEstimate, point.cumulativeIsEstimate))
    }

    @Test
    fun `a picked grade makes an estimate, even in a ranked term, until the school's own comes`() {
        val waiting = report.copy(
            courses = listOf(
                course("1141", "A", credits = 3f, grade = "A"), pending("1141", "P", 1f), pending("1142", "Q", 2f),
            ),
        )
        assertEquals(listOf(3.9), GpaTrendPoint.trendFor(waiting).map { it.semester.gpa })

        val picked = mapOf("1141-P" to "B", "1142-Q" to "A+")
        val trend = GpaTrendPoint.trendFor(waiting.applying(picked))
        assertEquals(listOf((4.0 * 3 + 3.0) / 4, 4.3), trend.map { it.semester.gpa })
        assertTrue(trend.all { it.semesterIsEstimate && it.semester.classRank == null })

        val withdrawn = waiting.applying(mapOf("1141-P" to "withdrew", "1142-Q" to "withdrew"))
        assertEquals(listOf(4.0), GpaTrendPoint.trendFor(withdrawn).map { it.semester.gpa })
        val failed = waiting.applying(mapOf("1141-P" to "X"))
        assertEquals(listOf(3.0), GpaTrendPoint.trendFor(failed).map { it.semester.gpa })

        val graded = waiting.copy(courses = waiting.courses.map { if (it.code == "P") course("1141", "P", 1f, "C") else it })
        assertNull(graded.applying(picked).courses.first { it.code == "P" }.manualGrade)
        assertEquals(3.9, GpaTrendPoint.trendFor(graded.applying(picked)).first().semester.gpa)
    }

    @Test
    fun `a pick in an earlier term changes the later terms' cumulative GPA alone`() {
        val stats = RankingStats(classRank = 1, deptRank = 2, gpa = 4.0)
        val ranked = ScoreReport.EMPTY.copy(
            rankings = listOf("1132", "1141", "1142").map { SemesterRanking(it, stats, stats) },
            courses = listOf(
                course("1132", "A", 3f, "A"), course("1141", "B", 3f, "A"), pending("1141", "P", 3f), course("1142", "C", 3f, "A"),
            ),
        )
        assertTrue(GpaTrendPoint.trendFor(ranked).all { !it.cumulativeIsEstimate && it.cumulative == stats })

        val trend = GpaTrendPoint.trendFor(ranked.applying(mapOf("1141-P" to "E")))
        assertEquals(listOf(4.0, 2.0, 4.0), trend.map { it.semester.gpa })
        assertEquals(listOf(false, true, false), trend.map { it.semesterIsEstimate })
        assertEquals(listOf(1, null, 1), trend.map { it.semester.classRank })
        assertEquals(listOf(4.0, 24.0 / 9, 3.0), trend.map { it.cumulative.gpa })
        assertEquals(listOf(false, true, true), trend.map { it.cumulativeIsEstimate })
        assertEquals(listOf(1, null, null), trend.map { it.cumulative.classRank })
    }

    @Test
    fun `a picked grade never reaches the cached report`() {
        val picked = ScoreReport.EMPTY.copy(courses = listOf(pending("1142", "Q", 2f))).applying(mapOf("1142-Q" to "A+"))
        assertEquals(ManualGrade.A_PLUS, picked.courses.single().manualGrade)

        val stored = Gson().fromJson(Gson().toJson(picked), ScoreReport::class.java)
        assertNull(stored.courses.single().manualGrade)
    }

    @Test
    fun `an empty report has no trend`() {
        assertEquals(emptyList<GpaTrendPoint>(), GpaTrendPoint.trendFor(ScoreReport.EMPTY))
    }
}
