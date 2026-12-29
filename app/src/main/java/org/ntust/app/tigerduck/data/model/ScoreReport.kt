package org.ntust.app.tigerduck.data.model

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
