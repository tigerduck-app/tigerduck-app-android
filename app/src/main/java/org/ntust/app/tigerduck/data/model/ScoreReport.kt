package org.ntust.app.tigerduck.data.model

import org.ntust.app.tigerduck.shared.time.AcademicTerm

data class ScoreReport(
    val student: String,
    val currentTerm: String,
    val rankings: List<SemesterRanking>,
    val courses: List<CourseGrade>,
    val creditSummary: CreditSummary
) {
    companion object {
        val EMPTY = ScoreReport(
            student = "",
            currentTerm = "",
            rankings = emptyList(),
            courses = emptyList(),
            creditSummary = CreditSummary.EMPTY
        )
    }

    /**
     * This report with the grades the student picked ([ManualGrade.raw] by [CourseGrade.manualGradeKey])
     * on its pending courses. A course the school graded takes none, so the school's grade replaces the pick.
     */
    fun applying(manualGrades: Map<String, String>): ScoreReport = copy(
        courses = courses.map { course ->
            if (course.status != GradeStatus.PENDING) return@map course
            course.copy(manualGrade = ManualGrade.ofRaw(manualGrades[course.manualGradeKey]))
        },
    )

    /**
     * [creditSummary] with the credits of grades already in taken out of its in-progress total, into
     * the earned one unless the course earns none: the school's table keeps a course in progress after
     * its grade came, until the term is ranked. A summer term may get no ranking, so an in-progress
     * total below the grades' credits is taken as the newest terms', and within a term as the courses
     * that earn none first. A grade the student picked moves nothing.
     */
    val currentCredits: CreditSummary
        get() {
            val lastRanked = rankings.filter { it.semester.gpa != null }.map { it.term }.maxWithOrNull(AcademicTerm::compareStable)
            val graded = courses.filter {
                (it.status == GradeStatus.GRADED || it.status == GradeStatus.PASS_FAIL_GRADED) &&
                    (lastRanked == null || AcademicTerm.compareStable(it.term, lastRanked) > 0)
            }
            val pending = courses.filter { it.status == GradeStatus.PENDING }.totalCredits()
            val moved = minOf(creditSummary.enrolled.total - pending, graded.totalCredits())
            if (moved <= 0f) return creditSummary
            var left = moved
            var earned = 0f
            val newestFirst = graded.groupBy { it.term }.toSortedMap(AcademicTerm.newestFirstStable).values
            for (course in newestFirst.flatMap { term -> term.sortedBy { it.earnsCredit } }) {
                val moving = minOf(left, course.credits ?: 0f)
                left -= moving
                if (course.earnsCredit) earned += moving
            }
            return creditSummary.copy(
                earned = creditSummary.earned.copy(total = creditSummary.earned.total + earned),
                enrolled = creditSummary.enrolled.copy(total = creditSummary.enrolled.total - moved),
            )
        }

    private fun List<CourseGrade>.totalCredits(): Float = fold(0f) { sum, course -> sum + (course.credits ?: 0f) }
}

data class SemesterRanking(
    val term: String,
    val semester: RankingStats,
    val cumulative: RankingStats
)

data class RankingStats(
    val classRank: Int? = null,
    val deptRank: Int? = null,
    val gpa: Double? = null
)

data class CourseGrade(
    val index: Int? = null,
    val term: String,
    val code: String,
    val name: String,
    /** Fractional: NTUST issues half credits. */
    val credits: Float? = null,
    val creditType: CreditType = CreditType.UNKNOWN,
    val grade: String = "",
    val status: GradeStatus = GradeStatus.UNKNOWN,
    val remark: String = "",
    val geDimension: String? = null,
    val distanceLearning: Boolean = false,
    /**
     * The grade the student picked while the school has none: see [ScoreReport.applying]. Transient,
     * so the cached report never holds it, and null in every report read from the cache.
     */
    @Transient val manualGrade: ManualGrade? = null,
) {
    val id: String get() = "$term-$code-${index ?: -1}"

    /** What a picked grade is kept under. */
    val manualGradeKey: String get() = "$term-$code"

    /** The outcome of a pass-fail course, which [GradeStatus.PASS_FAIL_GRADED] leaves in the raw grade. */
    val passedPassFail: Boolean get() = grade == "通過"

    /**
     * Whether a graded course counts toward the earned credits. The pass mark is C-, but a graduate
     * student's is higher: the school's table writes their failed course as [CreditType.NOT_EARNED].
     */
    val earnsCredit: Boolean
        get() = when {
            creditType == CreditType.NOT_EARNED || creditType == CreditType.NOT_COUNTED -> false
            status == GradeStatus.PASS_FAIL_GRADED -> passedPassFail
            else -> (NtustGradePoints.pointsForGrade(grade) ?: PASS_MARK) >= PASS_MARK
        }

    private companion object {
        /** C-'s grade points. */
        const val PASS_MARK = 1.7
    }
}

/** A grade the student may pick for a course the school has not graded, in the menu's order. */
enum class ManualGrade(val raw: String) {
    A_PLUS("A+"), A("A"), A_MINUS("A-"),
    B_PLUS("B+"), B("B"), B_MINUS("B-"),
    C_PLUS("C+"), C("C"), C_MINUS("C-"),
    D("D"), E("E"), X("X"),
    WITHDREW("withdrew");

    companion object {
        fun ofRaw(raw: String?): ManualGrade? = entries.firstOrNull { it.raw == raw }
    }
}

enum class CreditType {
    NORMAL,
    EDUCATION_PROGRAM,
    NOT_COUNTED,
    NOT_REQUIRED,
    NOT_EARNED,
    UNKNOWN
}

enum class GradeStatus {
    GRADED,
    PENDING,

    /**
     * Course is graded on a pass/fail scale. The outcome (passed or failed)
     * is encoded in the raw `grade` string — `通過` means passed, `不通過`
     * means failed. Call sites MUST inspect `CourseGrade.grade` before
     * rendering "passed"/"failed" UI; this status alone does not indicate
     * success. Mirrors the iOS NTUSTScoreParser bucketing — don't split into
     * PASSED/FAILED variants without coordinating the same change there.
     */
    PASS_FAIL_GRADED,
    WITHDREW,
    EXEMPTED,
    UNKNOWN
}

data class CreditSummary(
    val earned: CreditBreakdown,
    val enrolled: CreditBreakdown,
    val total: CreditBreakdown
) {
    companion object {
        val EMPTY = CreditSummary(
            earned = CreditBreakdown.ZERO,
            enrolled = CreditBreakdown.ZERO,
            total = CreditBreakdown.ZERO
        )
    }
}

data class CreditBreakdown(
    val inPerson: Float,
    val distance: Float,
    val total: Float
) {
    companion object {
        val ZERO = CreditBreakdown(0f, 0f, 0f)
    }
}
