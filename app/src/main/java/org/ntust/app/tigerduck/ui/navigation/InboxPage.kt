package org.ntust.app.tigerduck.ui.navigation

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.navArgument
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.inbox.InboxRoutes
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodleRoutes
import org.ntust.app.tigerduck.ui.screen.inbox.InboxPlace
import org.ntust.app.tigerduck.ui.screen.inbox.InboxScreen
import org.ntust.app.tigerduck.ui.screen.penpals.PenPalRoutes

/** The notifications page, over Home from its bell, or from its notification with the item to open. */
internal fun NavGraphBuilder.inboxPage(navController: NavController) {
    page(
        InboxRoutes.PAGE,
        arguments = listOf(navArgument(InboxRoutes.ARG_ITEM) { type = NavType.StringType; nullable = true }),
    ) { entry ->
        InboxScreen(
            opening = entry.arguments?.getString(InboxRoutes.ARG_ITEM),
            onBack = { navController.popIfTop(entry) },
            onOpen = { place ->
                // The student may have left while the assignments were asked again.
                if (navController.currentBackStackEntry?.id == entry.id) place.route?.let { navController.navigate(it) }
            },
        )
    }
}

private val InboxPlace.route: String?
    get() = when (this) {
        is InboxPlace.Announcement -> MoodleRoutes.announcement(courseId, discussionId)
        is InboxPlace.Assignment -> Screen.Assignment.route(id)
        InboxPlace.Scores -> AppFeature.SCORE.toRoute()
        InboxPlace.PenPalRequests -> PenPalRoutes.REQUESTS
        is InboxPlace.PenPal -> PenPalRoutes.page(id)
        InboxPlace.PenPals -> Screen.PenPals.route
        is InboxPlace.AssignmentOnMoodle -> null
    }
