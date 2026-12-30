package org.ntust.app.tigerduck.data.model

import org.ntust.app.tigerduck.shared.time.AcademicTerm

/**
 * One term on the GPA trend: the school's published ranking as it is, or a GPA
 * computed from the grades in so far — while the ranking is not out yet, and
 * wherever a grade the student picked counts. A computed GPA is an estimate
 * while a course it spans is still pending, a picked one included.
 *
 * Derived from a [ScoreReport] on demand and never written to disk, so
 * unlike the models it is built from this one carries no Gson or upgrade
 * constraints.
 */
data class GpaTrendPoint(
    val term: String,
    val semester: RankingStats,
    val cumulative: RankingStats,
    val semesterIsEstimate: Boolean = false,
    val cumulativeIsEstimate: Boolean = false,
) {
    /** Ranks are the school's to award, so a computed cumulative GPA has none. */
    private fun withComputedCumulative(coursesSoFar: List<CourseGrade>) = copy(
        cumulative = RankingStats(gpa = NtustGradePoints.gpaOf(coursesSoFar)),
        cumulativeIsEstimate = coursesSoFar.hasPending(),
    )

    companion object {

        private fun List<CourseGrade>.hasPending() = any { it.status == GradeStatus.PENDING }

        private fun List<CourseGrade>.hasPicked() = any { it.manualGrade != null }

        /**
         * Chronological trend for [report]: a point for each term with a
         * published GPA or a graded course. A term with a picked grade is
         * computed even once the school ranked it; from that term on, so is
         * every cumulative GPA, while the later terms' own stay the school's.
         *
         * A term whose courses are all still pending yields no point at all
         * — there is nothing to average, and a zero would read as a real bad
         * term rather than an absent one.
         */
        fun trendFor(report: ScoreReport): List<GpaTrendPoint> {
            val coursesByTerm = report.courses.groupBy { it.term }
            // First ranking wins on a duplicate term, matching iOS. NTUST has
            // never sent one; picking the same side on both platforms keeps
            // them from disagreeing if it ever does.
            val rankings = LinkedHashMap<String, SemesterRanking>()
            for (ranking in report.rankings) {
                if (!rankings.containsKey(ranking.term)) rankings[ranking.term] = ranking
            }

            return (coursesByTerm.keys + rankings.keys).sortedWith(AcademicTerm::compareStable).mapNotNull { term ->
                val courses = coursesByTerm[term].orEmpty()
                // The cumulative estimate spans every graded course up to and including this
                // term, so that series keeps running past the last term the school has ranked.
                val coursesSoFar = report.courses.filter { AcademicTerm.compareStable(it.term, term) <= 0 }
                val ranking = rankings[term]
                if (ranking?.semester?.gpa != null && !courses.hasPicked()) {
                    val published = GpaTrendPoint(term, ranking.semester, ranking.cumulative)
                    return@mapNotNull if (coursesSoFar.hasPicked()) published.withComputedCumulative(coursesSoFar) else published
                }
                val gpa = NtustGradePoints.gpaOf(courses) ?: return@mapNotNull null
                GpaTrendPoint(term, RankingStats(gpa = gpa), RankingStats(), semesterIsEstimate = courses.hasPending())
                    .withComputedCumulative(coursesSoFar)
            }
        }
    }
}
