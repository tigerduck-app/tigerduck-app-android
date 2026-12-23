package org.ntust.app.tigerduck.ui.navigation

import android.app.Application
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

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
        MoodleRoutes.COURSE_DETAIL, Screen.OpenSourceLicenses.route,
    )

    private fun show(start: String = Screen.Home.route) {
        // The fall asks for every frame, so the clock moves only when a test moves it.
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            nav = rememberNavController()
            HomeSnowfallOver(nav, snowing) {
                NavHost(nav, startDestination = start) {
                    pages.forEach { route -> page(route) { Text("page $route") } }
                }
            }
        }
        pass(500)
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
    fun `Home opened from More snows until it is closed, a feature opened over Home does not`() {
        show(start = Screen.More.route)
        fall().assertDoesNotExist()

        go { navigate(Screen.Home.route) }
        fall().assertExists()
        go(millis = 500) { popBackStack() }
        copy().assertExists()
        runOut()
        fall().assertDoesNotExist()

        go { navigate(Screen.Home.route) }
        go { navigate(Screen.Library.route) }
        runOut()
        fall().assertDoesNotExist()
        go { popBackStack() }
        fall().assertExists()
    }

    @Test
    fun `a page comes back as it was opened, over Home or not`() {
        show()
        go { navigate(MoodleRoutes.COURSE_DETAIL) }
        go { navigate(Screen.Library.route) }
        go { navigate(Screen.OpenSourceLicenses.route) }
        runOut()
        fall().assertDoesNotExist()

        go { popBackStack(MoodleRoutes.COURSE_DETAIL, inclusive = false) }
        fall().assertExists()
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
    fun `Home is Home, a feature's page is not, and any other is where it was opened`() {
        assertEquals(true, homeShows(Screen.Home.route))
        AppFeature.entries.filter { it != AppFeature.HOME }.forEach { assertEquals(it.name, false, homeShows(it.toRoute())) }
        assertEquals("opened by a notification", false, homeShows(Screen.SchoolMailMessage.route))
        assertEquals(false, homeShows(Screen.AnnouncementDetail.route))
        assertNull(homeShows(MoodleRoutes.COURSE_DETAIL))
        assertNull(homeShows(Screen.Assignment.route))
        assertNull(homeShows(null))
    }
}
