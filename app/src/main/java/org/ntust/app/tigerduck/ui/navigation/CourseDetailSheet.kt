// The class table's selected course as iOS presents it: a sheet that opens at
// half height, drags to full and moves as iOS's does (DetentSheet). It is up
// over the page the course was picked on, Home or the class table. The Moodle
// pages it opens, and a member's mail, are pages of the app's own navigation
// (coursePages), full screen, which slide in over the sheet and off it again
// (CourseSheetOver).

package org.ntust.app.tigerduck.ui.navigation

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.compose.NavHost
import org.ntust.app.tigerduck.ui.AppState
import org.ntust.app.tigerduck.ui.screen.classtable.ClassTableViewModel
import org.ntust.app.tigerduck.ui.screen.classtable.CourseDetailSheetPage
import org.ntust.app.tigerduck.ui.screen.classtable.LocalOwnerCourseColors
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodleRoutes
import org.ntust.app.tigerduck.ui.screen.score.ScoreCourseSheet
import org.ntust.app.tigerduck.ui.screen.score.ScoreCourseSheetPage

/** Whether [entry] is the page on top: false from the moment a page is opened over it. */
@Composable
internal fun NavController.isOnTop(entry: NavBackStackEntry): Boolean {
    // Seeded with the page on top now: the flow's first answer comes a frame late, and a sheet
    // open across a change of dark mode would close for that frame.
    val current by currentBackStackEntryFlow.collectAsState(initial = currentBackStackEntry)
    return current?.id == entry.id
}

/**
 * Holds the view models of the sheet's page: past the activity being recreated, as for a change
 * of dark mode, which keeps the sheet open, but not past the sheet. A NavHost keeps its pages' view
 * models with the owner around it, and one that leaves the screen without popping them leaves them
 * there, so the activity's own would keep every closed sheet's.
 */
internal class CourseDetailSheetModels : ViewModel(), ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()

    /** Once the sheet has closed: the next one builds a navigation of its own. */
    fun close() = viewModelStore.clear()

    override fun onCleared() = viewModelStore.clear()
}

/** The score page's course, whose sheet is the same one; see [CourseDetailSheetOver]. */
internal val LocalScoreCourseSheet = staticCompositionLocalOf<ScoreCourseSheet?> { null }

/**
 * [content], the whole app, with the selected course's sheet over it, on the page that shows it
 * with [CourseDetailSheetOn], or the score page's with [ScoreCourseSheetOn]; closing it clears the selection.
 */
@Composable
internal fun CourseDetailSheetOver(navController: NavController, appState: AppState, content: @Composable (CourseSheet) -> Unit) {
    // The class table's own, held at the activity.
    val classTable: ClassTableViewModel = hiltViewModel()
    val models: CourseDetailSheetModels = viewModel()
    val selected by classTable.selectedCourse.collectAsStateWithLifecycle()
    val score: ScoreCourseSheet = hiltViewModel()
    val moodleIds by classTable.moodleCourseIdMap.collectAsStateWithLifecycle()
    val graded = score.pick
    val isOpen = selected != null || graded != null
    LaunchedEffect(isOpen) { if (!isOpen) models.close() }
    CompositionLocalProvider(LocalScoreCourseSheet provides score) {
        CourseSheetOver(
            navController = navController,
            course = graded?.course?.id ?: selected?.courseNo,
            onClosed = {
                score.pick = null
                classTable.clearSelection()
            },
            sheetContent = { place, openPage ->
                CourseSheetNavigation(models, place) {
                    if (graded != null) ScoreCourseSheetPage(graded, moodleIds, appState.browserPreference, openPage, place.scroll)
                    else ClassTableCourse(classTable, appState.browserPreference, place, openPage)
                }
            },
            content = content,
        )
    }
}

/** Shows the sheet of the course picked on the score page, [entry]'s, while there is one. */
@Composable
internal fun AnimatedVisibilityScope.ScoreCourseSheetOn(sheet: CourseSheet, entry: NavBackStackEntry) =
    CourseSheetPage(sheet, entry, picked = LocalScoreCourseSheet.current?.pick != null)

/** Shows the selected course's [sheet] on [entry]'s page, while there is one. */
@Composable
internal fun AnimatedVisibilityScope.CourseDetailSheetOn(sheet: CourseSheet, classTable: ClassTableViewModel, entry: NavBackStackEntry) {
    val selected by classTable.selectedCourse.collectAsStateWithLifecycle()
    CourseSheetPage(sheet, entry, picked = selected != null)
}

/**
 * A navigation of the course's [page] alone: its entry gives the page's view models a home in
 * [models], which goes with the sheet's course.
 */
@Composable
private fun CourseSheetNavigation(models: CourseDetailSheetModels, place: CourseSheetPlace, page: @Composable () -> Unit) {
    // The navigation builds its pages once; what they show is read anew.
    val shown by rememberUpdatedState(page)
    CompositionLocalProvider(LocalViewModelStoreOwner provides models) {
        NavHost(
            navController = place.navController,
            startDestination = MoodleRoutes.COURSE_DETAIL,
            // The rest of the sheet's height whatever the page, so a short page doesn't leave
            // the sheet's lower part empty of it.
            modifier = Modifier.fillMaxSize(),
        ) {
            page(MoodleRoutes.COURSE_DETAIL) { shown() }
        }
    }
}

@Composable
private fun ClassTableCourse(
    classTable: ClassTableViewModel,
    browserPreference: String,
    place: CourseSheetPlace,
    onOpenPage: (String) -> Unit,
) {
    // A pen pal's course in the colors they gave it; one opened from Home is the user's own.
    val shown by classTable.shownTable.collectAsStateWithLifecycle()
    val owner = shown.ownerColors.takeIf { classTable.selectedCourseIsSomeoneElses }
    CompositionLocalProvider(LocalOwnerCourseColors provides owner) {
        CourseDetailSheetPage(
            viewModel = classTable,
            browserPreference = browserPreference,
            onOpenRoute = onOpenPage,
            scrollState = place.scroll,
        )
    }
}
