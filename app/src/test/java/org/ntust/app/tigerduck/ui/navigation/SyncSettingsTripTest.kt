package org.ntust.app.tigerduck.ui.navigation

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.appicon.AppIcon
import org.ntust.app.tigerduck.penpal.PenPalLinkModel
import org.ntust.app.tigerduck.penpal.quietPenPalLink
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.PenPalCodeViewModel
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The pairing code comes back from TigerSync's page, as iOS's sheet stands under the settings. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SyncSettingsTripTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val restoration by lazy { StateRestorationTester(composeRule) }
    private val tabTap = TabTap()
    private lateinit var navController: NavHostController
    private val signIn = SignInSeries().current
    private val codes by lazy {
        PenPalCodeViewModel(
            buildPairs = { true },
            newModel = { PenPalLinkModel(signIn, "B11300000", quietPenPalLink(composeRule.activity), { false }, { null }) },
            schoolChanges = MutableStateFlow(true),
            launcherIcon = flowOf(AppIcon.DEFAULT),
            save = { _, _, _ -> true },
        )
    }

    @Composable
    private fun Pages() {
        navController = rememberNavController()
        NavHost(navController, startDestination = Screen.Home.route) {
            listOf(Screen.Home, Screen.ClassTable, Screen.Library, Screen.CloudSync, Screen.SyncContent).forEach { composable(it.route) {} }
        }
        EndsSyncSettingsTrip(navController, codes)
    }

    private fun step(action: NavHostController.() -> Unit) {
        composeRule.runOnIdle { navController.action() }
        composeRule.waitForIdle()
    }

    private fun NavHostController.tab(screen: Screen) = navigateToTab(screen.route, firstTab = Screen.Home.route, tabTap)

    /** On the class table, Go to settings. */
    @Before
    fun goToSettings() {
        restoration.setContent { Pages() }
        step { tab(Screen.ClassTable) }
        step { codes.tripStarted(startSyncSettingsTrip()) }
        assertEquals(Screen.CloudSync.route, navController.currentDestination?.route)
        assertNull(codes.model.value)
    }

    @Test
    fun `back shows the code again, from a page opened over TigerSync's too`() {
        step { navigate(Screen.SyncContent.route) }
        step { popBackStack() }
        assertNull("still in the settings", codes.model.value)

        step { popBackStack() }
        assertNotNull(codes.model.value)
    }

    @Test
    fun `the tab it was opened from is a way back too`() {
        step { tab(Screen.ClassTable) }
        assertNotNull(codes.model.value)
    }

    @Test
    fun `another tab is not, and going back to the page later shows nothing`() {
        step { tab(Screen.Library) }
        assertNull(codes.model.value)
        step { tab(Screen.ClassTable) }
        assertNull(codes.model.value)
    }

    @Test
    fun `the page made again, as by a rotation, still finds the way back`() {
        restoration.emulateSavedInstanceStateRestore()
        assertEquals(Screen.CloudSync.route, navController.currentDestination?.route)
        assertNull(codes.model.value)

        step { popBackStack() }
        assertNotNull(codes.model.value)
    }
}
