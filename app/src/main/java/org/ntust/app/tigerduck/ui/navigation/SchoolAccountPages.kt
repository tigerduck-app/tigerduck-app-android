package org.ntust.app.tigerduck.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavGraphBuilder
import org.ntust.app.tigerduck.ui.screen.informationsystem.openInformationSystemLink
import org.ntust.app.tigerduck.evaluation.SchoolEvaluationSite
import org.ntust.app.tigerduck.ui.screen.emptyclassroom.EmptyClassroomScreen
import org.ntust.app.tigerduck.ui.screen.evaluation.CourseEvaluationScreen
import org.ntust.app.tigerduck.ui.screen.inbox.MarksGradesRead
import org.ntust.app.tigerduck.ui.screen.informationsystem.InformationSystemScreen
import org.ntust.app.tigerduck.ui.screen.score.ScoreScreen

/**
 * The pages that read the school account's own data: signed out, each shows the lock, whose tap
 * goes to [onOpenSignInSettings]. Each one's ⋮ opens the page on the school's site it reads.
 */
internal fun NavGraphBuilder.schoolAccountPages(courseSheet: CourseSheet, browserPreference: () -> String, onOpenSignInSettings: () -> Unit) {
    page(Screen.Score.route) { entry ->
        MarksGradesRead()
        val courses = LocalScoreCourseSheet.current
        ScoreScreen(
            onOpenSignInSettings = onOpenSignInSettings,
            onOpenWebPage = schoolPageOpener(browserPreference),
            onOpenCourse = { courses?.pick = it },
        )
        ScoreCourseSheetOn(courseSheet, entry)
    }
    page(Screen.InformationSystem.route) {
        val open = schoolPageOpener(browserPreference)
        InformationSystemScreen(onOpenLink = { _, url -> open(url) }, onOpenSignInSettings = onOpenSignInSettings)
    }
    page(Screen.CourseEvaluation.route) {
        val context = LocalContext.current
        CourseEvaluationScreen(
            // The school's own page, in the TigerDuck browser, which signs the site in.
            onOpenWeb = { openInformationSystemLink(context, SchoolEvaluationSite.ENTRY_URL, browserPreference) },
            onOpenSignInSettings = onOpenSignInSettings,
        )
    }
    page(Screen.EmptyClassroom.route) {
        EmptyClassroomScreen(onOpenSignInSettings = onOpenSignInSettings, onOpenWebPage = schoolPageOpener(browserPreference))
    }
}

/**
 * Opens a school page in the TigerDuck browser, which signs each school site in; elsewhere as any
 * link when it cannot open: the portal's links, and each page's own page from its ⋮.
 */
@Composable
private fun schoolPageOpener(browserPreference: () -> String): (String) -> Unit {
    val context = LocalContext.current
    return { url -> openInformationSystemLink(context, url, browserPreference) }
}
