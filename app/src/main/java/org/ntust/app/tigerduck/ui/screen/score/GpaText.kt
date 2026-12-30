package org.ntust.app.tigerduck.ui.screen.score

import org.ntust.app.tigerduck.data.model.GpaTrendPoint

/** A GPA as the score page shows it, an estimate ending in an asterisk, which [spoken] says in words. */
internal data class GpaText(val shown: String, val spoken: String)

internal fun gpaText(gpa: Double?, isEstimate: Boolean, provisionalLabel: String): GpaText {
    val number = gpa?.let { "%.2f".format(it) } ?: return GpaText("—", "—")
    return if (isEstimate) GpaText("$number*", "$number, $provisionalLabel") else GpaText(number, number)
}

/** Whether [scope]'s GPA of this term is an estimate. */
internal fun GpaTrendPoint.isEstimate(scope: ScoreViewModel.RankingScope): Boolean =
    if (scope == ScoreViewModel.RankingScope.SEMESTER) semesterIsEstimate else cumulativeIsEstimate

/** The places in [points] whose stretch from the point before is dashed: an estimate is at either end of it. */
internal fun dashedStretches(points: List<GpaTrendPoint>, scope: ScoreViewModel.RankingScope): List<Int> =
    (1..points.lastIndex).filter { points[it].isEstimate(scope) || points[it - 1].isEstimate(scope) }
