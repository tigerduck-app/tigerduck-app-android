package org.ntust.app.tigerduck.ui.navigation

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.penpal.PenPalAssignment
import org.ntust.app.tigerduck.penpal.PenPalRefresh
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.PenPalAssignmentRoutes
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.ShownPenPalAssignments
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodleRoutes
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The pages the course detail opens, on a real NavHost: full screen, in the app's own navigation. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class CoursePagesTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var navController: NavHostController
    private var classTableOnTop = false

    /** The pen pal's assignments the class table shows: one, of the pen pal [PAL]. */
    private val penPalAssignments = MutableStateFlow(
        ShownPenPalAssignments(
            PAL, "1151",
            PenPalRefresh.HeldAssignments("7", listOf(PenPalAssignment(3, "1151", "CS1010001", "還開著的作業", null, null, "內文", done = false))),
        ),
    )

    private fun showNavigation() {
        composeRule.setContent {
            navController = rememberNavController()
            NavHost(navController = navController, startDestination = Screen.ClassTable.route) {
                composable(Screen.ClassTable.route) { entry -> classTableOnTop = navController.isOnTop(entry) }
                coursePages(navController, penPalAssignments, browserPreference = { "" })
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun `every page the course detail opens is a page of the app's navigation`() {
        showNavigation()
        val routes = listOf(
            MoodleRoutes.ANNOUNCEMENTS,
            MoodleRoutes.ANNOUNCEMENT,
            MoodleRoutes.MATERIALS,
            MoodleRoutes.FORUMS,
            MoodleRoutes.FORUM,
            MoodleRoutes.DISCUSSION,
            MoodleRoutes.ASSIGNMENTS,
            MoodleRoutes.ASSIGNMENT,
            MoodleRoutes.GRADES,
            MoodleRoutes.MEMBERS,
            MoodleRoutes.MEMBER,
            PenPalAssignmentRoutes.ASSIGNMENT,
        )
        composeRule.runOnIdle {
            routes.forEach { assertNotNull(it, navController.graph.findNode(it)) }
        }
    }

    @Test
    fun `a pen pal's assignment opens its own page, which closes once the pen pal no longer lists it`() {
        showNavigation()
        composeRule.runOnIdle { navController.navigate(PenPalAssignmentRoutes.assignment(PAL, "1151", "CS1010001", 3)) }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("內文").assertIsDisplayed()
        assertFalse(classTableOnTop)

        penPalAssignments.value = penPalAssignments.value.copy(held = PenPalRefresh.HeldAssignments("8", emptyList()))
        composeRule.waitForIdle()

        assertTrue("the page closed", classTableOnTop)
        composeRule.onNodeWithText("內文").assertDoesNotExist()
    }

    @Test
    fun `the page on top reads as on top from its first frame`() {
        // A sheet open across a change of dark mode would otherwise close for a frame, and come
        // back rebuilt at half height.
        var firstFrame: Boolean? = null
        composeRule.setContent {
            navController = rememberNavController()
            NavHost(navController = navController, startDestination = Screen.ClassTable.route) {
                composable(Screen.ClassTable.route) { entry ->
                    val onTop = navController.isOnTop(entry)
                    if (firstFrame == null) firstFrame = onTop
                }
            }
        }
        composeRule.waitForIdle()
        assertTrue(firstFrame == true)
    }

    @Test
    fun `the sheet's page is off the top while a page it opened shows, and back on top after a back`() {
        // A stand-in page under a course route: the Moodle screens need Hilt, which this test has not.
        composeRule.setContent {
            navController = rememberNavController()
            NavHost(navController = navController, startDestination = Screen.ClassTable.route) {
                composable(Screen.ClassTable.route) { entry -> classTableOnTop = navController.isOnTop(entry) }
                composable(MoodleRoutes.ASSIGNMENTS) {}
            }
        }
        composeRule.waitForIdle()
        assertTrue(classTableOnTop)

        composeRule.runOnIdle { navController.navigate(MoodleRoutes.assignments(42)) }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        assertFalse("the sheet steps aside the moment the page opens", classTableOnTop)

        composeRule.runOnIdle { navController.popBackStack() }
        composeRule.waitForIdle()
        assertTrue(classTableOnTop)
    }

    @Test
    fun `a tap on the course name of an assignment's page goes back to the page the sheet is on`() {
        composeRule.setContent {
            navController = rememberNavController()
            NavHost(navController = navController, startDestination = Screen.Home.route) {
                composable(Screen.Home.route) {}
                composable(Screen.ClassTable.route) { entry -> classTableOnTop = navController.isOnTop(entry) }
                composable(MoodleRoutes.ASSIGNMENTS) {}
                composable(MoodleRoutes.ASSIGNMENT) {}
            }
        }
        composeRule.runOnIdle {
            navController.navigate(Screen.ClassTable.route)
            navController.navigate(MoodleRoutes.assignments(42))
            navController.navigate(MoodleRoutes.assignment(42, "7"))
        }
        composeRule.waitForIdle()
        val assignment = navController.currentBackStackEntry!!

        composeRule.runOnIdle { navController.popToCourse(assignment) }
        composeRule.waitForIdle()
        assertTrue("past the course's assignments list too", classTableOnTop)

        // A second tap as the page leaves pops nothing more.
        composeRule.runOnIdle { navController.popToCourse(assignment) }
        composeRule.waitForIdle()
        assertTrue(classTableOnTop)
    }

    @Test
    fun `a course opened by its name alone shows its first class of the week`() {
        val course = Course.fromSchedule("CS1001301", "X", schedule = mapOf(4 to listOf("6"), 2 to listOf("3", "4")))
        assertEquals(2 to "3", firstMeeting(course))
        assertEquals(1 to "", firstMeeting(Course.fromSchedule("CS1001301", "X")))
    }

    private companion object {
        const val PAL = "0b8f5f2e-6a43-4c8e-9a0c-2f4b7f7b9d11"
    }
}

class CourseDetailSheetModelsTest {

    class Probe : ViewModel() {
        var cleared = false
        override fun onCleared() {
            cleared = true
        }
    }

    private fun probeIn(models: CourseDetailSheetModels): Probe =
        ViewModelProvider.create(models, ViewModelProvider.NewInstanceFactory())[Probe::class]

    @Test
    fun `closing the sheet clears the view models of its pages`() {
        val models = CourseDetailSheetModels()
        val probe = probeIn(models)

        models.close()

        assertTrue(probe.cleared)
    }

    @Test
    fun `the sheet opened next gets view models of its own`() {
        val models = CourseDetailSheetModels()
        val first = probeIn(models)
        models.close()

        assertTrue(probeIn(models) !== first)
    }

    @Test
    fun `leaving the class table clears the view models of an open sheet`() {
        val page = ViewModelStore()
        val models = ViewModelProvider.create(page, ViewModelProvider.NewInstanceFactory())[CourseDetailSheetModels::class]
        val probe = probeIn(models)

        page.clear()

        assertTrue(probe.cleared)
    }
}
