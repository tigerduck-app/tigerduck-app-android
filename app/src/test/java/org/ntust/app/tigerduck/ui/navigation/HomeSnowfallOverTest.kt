package org.ntust.app.tigerduck.ui.navigation

import android.app.Application
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.rememberNavController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodleRoutes
import org.ntust.app.tigerduck.ui.screen.home.snow.HomeSnowTags
import org.ntust.app.tigerduck.ui.screen.home.snow.LocalSnowRandom
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.random.Random

/**
 * Where it snows as the user goes about the app, as iOS's one overlay over its tabs
 * (tigerduck-app#1244): from Home and the pages opened over it, whose flakes fall out over the page
 * Home is left for, on which its snow bank fades out over a second.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class HomeSnowfallOverTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var nav: NavHostController
    private var snowing by mutableStateOf(true)

    private val pages = listOf(
        Screen.Home.route, Screen.ClassTable.route, Screen.More.route, Screen.Library.route,
        MoodleRoutes.COURSE_DETAIL, Screen.OpenSourceLicenses.route, Screen.Score.route, Screen.Assignment.route,
    )
    private val tabs = listOf(AppFeature.HOME, AppFeature.CLASS_TABLE)

    private fun show(start: String = Screen.Home.route) {
        // The fall asks for every frame, so the clock moves only when a test moves it.
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            nav = rememberNavController()
            // The same flakes each time: by chance alone there may be none in the air yet when a test looks.
            CompositionLocalProvider(LocalSnowRandom provides remember { Random(1) }) {
                HomeSnowfallOver(nav, tabs, snowing) {
                    NavHost(nav, startDestination = start) {
                        pages.forEach { route -> page(route) { Text("page $route") } }
                    }
                }
            }
        }
        pass(3_000)
    }

    private fun pass(millis: Long) = composeRule.mainClock.advanceTimeBy(millis)

    private fun go(millis: Long = 100, move: NavHostController.() -> Unit) {
        composeRule.runOnUiThread { nav.move() }
        pass(millis)
    }

    private fun tab(route: String) = go { navigateToTab(route, firstTab = Screen.Home.route, TabTap()) }

    /** Long past the last flake of a stopped fall. */
    private fun runOut() = repeat(90) { pass(1_000) }

    private fun fall() = composeRule.onNodeWithTag(HomeSnowTags.FALL, useUnmergedTree = true)

    private fun copy() = composeRule.onNodeWithTag(HomeSnowTags.BANK_COPY, useUnmergedTree = true)

    @Test
    fun `flakes fall on over the tab after Home, and its bank fades out there in a second`() {
        show()
        fall().assertExists()
        copy().assertDoesNotExist()

        tab(Screen.ClassTable.route)
        composeRule.onNodeWithText("page classTable").assertExists()
        fall().assertExists()
        copy().assertExists().assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.HideFromAccessibility))

        pass(1_200)
        copy().assertDoesNotExist()
        fall().assertExists()
        runOut()
        fall().assertDoesNotExist()

        tab(Screen.More.route)
        copy().assertDoesNotExist()
        fall().assertDoesNotExist()
    }

    @Test
    fun `it snows on over the pages opened from Home, and stops once those are left for a tab`() {
        show()
        go { navigate(MoodleRoutes.COURSE_DETAIL) }
        go { navigate(Screen.OpenSourceLicenses.route) }
        copy().assertDoesNotExist()
        runOut()
        fall().assertExists()

        tab(Screen.ClassTable.route)
        copy().assertExists()
        runOut()
        fall().assertDoesNotExist()
    }

    @Test
    fun `a feature opened from Home that is no tab keeps the snow, as on Home's own stack`() {
        show()
        go(millis = 500) { navigate(Screen.Score.route) }
        copy().assertDoesNotExist()
        runOut()
        fall().assertExists()

        tab(Screen.ClassTable.route)
        copy().assertExists()
        runOut()
        fall().assertDoesNotExist()
    }

    @Test
    fun `Home opened from More snows until it is closed, over a feature opened from it too`() {
        show(start = Screen.More.route)
        go { navigate(Screen.Score.route) }
        fall().assertDoesNotExist()
        go(millis = 500) { popBackStack() }

        go { navigate(Screen.Home.route) }
        fall().assertExists()
        go { navigate(Screen.Library.route) }
        runOut()
        fall().assertExists()

        go(millis = 500) { popBackStack(Screen.More.route, inclusive = false) }
        copy().assertExists()
        runOut()
        fall().assertDoesNotExist()
    }

    @Test
    fun `a link away from Home ends the snow, and a back to Home starts it again`() {
        show()
        go { followLink(Screen.Library.route, LeaveGuard(), NO_OVERLAYS) { navigate(Screen.Library.route) } }
        copy().assertExists()
        go { navigate(Screen.OpenSourceLicenses.route) }
        runOut()
        fall().assertDoesNotExist()

        go { popBackStack(Screen.Home.route, inclusive = false) }
        fall().assertExists()
        go { navigate(Screen.Library.route) }
        runOut()
        fall().assertExists()
    }

    @Test
    fun `a link to an assignment is on Home, as iOS opens it`() {
        show()
        tab(Screen.ClassTable.route)
        runOut()
        fall().assertDoesNotExist()

        val assignment = Screen.Assignment.route("5")
        go { followLink(assignment, LeaveGuard(), NO_OVERLAYS) { navigate(assignment) } }
        fall().assertExists()
    }

    @Test
    fun `a page comes back as it was opened, over Home or not`() {
        show()
        go { navigate(MoodleRoutes.COURSE_DETAIL) }
        go { navigate(Screen.More.route) }
        go { navigate(Screen.OpenSourceLicenses.route) }
        runOut()
        fall().assertDoesNotExist()

        go { popBackStack(MoodleRoutes.COURSE_DETAIL, inclusive = false) }
        fall().assertExists()
    }

    /** The course sheet has a navigation of its own on the page it is over, whose page is a page too. */
    @Test
    fun `a page with a navigation inside shows one fading bank, not one more in there`() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            nav = rememberNavController()
            HomeSnowfallOver(nav, tabs, snowing = true) {
                NavHost(nav, startDestination = Screen.Home.route) {
                    page(Screen.Home.route) { Text("page home") }
                    page(Screen.ClassTable.route) {
                        NavHost(rememberNavController(), startDestination = MoodleRoutes.COURSE_DETAIL) {
                            page(MoodleRoutes.COURSE_DETAIL) { Text("the sheet's page") }
                        }
                    }
                }
            }
        }
        pass(500)

        tab(Screen.ClassTable.route)
        composeRule.onNodeWithText("the sheet's page").assertExists()
        composeRule.onAllNodesWithTag(HomeSnowTags.BANK_COPY, useUnmergedTree = true).assertCountEquals(1)
    }

    @Test
    fun `no snow, no fall and no fading bank`() {
        snowing = false
        show()
        tab(Screen.ClassTable.route)

        fall().assertDoesNotExist()
        copy().assertDoesNotExist()
    }

    @Test
    fun `with animations removed, neither falls nor fades`() {
        Settings.Global.putFloat(composeRule.activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        show()
        fall().assertDoesNotExist()
        tab(Screen.ClassTable.route)

        fall().assertDoesNotExist()
        copy().assertDoesNotExist()
    }

    @Test
    fun `Home is Home, a tab, More and Settings are not, and any other is where it was opened`() {
        assertEquals(true, homeShows(Screen.Home.route, tabs))
        listOf(Screen.ClassTable, Screen.More, Screen.Settings).forEach { assertEquals(it.route, false, homeShows(it.route, tabs)) }
        listOf(
            Screen.Score.route, Screen.Library.route, "placeholder/{feature}", Screen.Assignment.route,
            Screen.SchoolMailMessage.route, MoodleRoutes.COURSE_DETAIL, null,
        ).forEach { assertNull(it, homeShows(it, tabs)) }
        assertEquals("once it is a tab", false, homeShows(Screen.Score.route, tabs + AppFeature.SCORE))
    }

    private companion object {
        val NO_OVERLAYS = LinkOverlays({}, {}, {}, {}, {})
    }
}
