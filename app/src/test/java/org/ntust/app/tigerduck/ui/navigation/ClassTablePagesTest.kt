package org.ntust.app.tigerduck.ui.navigation

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.ui.screen.penpals.PenPalRoutes
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A pen pal's page opens from the class table list or the pen pals' page, one page per tap it takes. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ClassTablePagesTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var nav: NavHostController

    /** The list's page, which a tap it takes opens from. */
    private lateinit var shown: NavBackStackEntry

    private fun openPenPal(id: String) = nav.openFrom(shown, PenPalRoutes.page(id))

    private fun showList(list: Screen = Screen.ClassTableList) = composeRule.setContent {
        nav = rememberNavController()
        NavHost(nav, startDestination = list.route) {
            composable(list.route) { entry ->
                shown = entry
                Text("list")
            }
            composable(PenPalRoutes.PAGE) { entry -> Text("pen pal ${entry.arguments?.getString(PenPalRoutes.ARG_ID)}") }
        }
    }

    private fun pages() = nav.currentBackStack.value
        .filter { it.destination.route == PenPalRoutes.PAGE }
        .map { it.arguments?.getString(PenPalRoutes.ARG_ID) }

    @Test
    fun `a tap the list takes as it gives way opens nothing more, so no page is reused for another pen pal`() {
        showList()

        composeRule.runOnUiThread {
            openPenPal("ming")
            openPenPal("ming")
            openPenPal("hua")
        }
        composeRule.waitForIdle()

        assertEquals(listOf("ming"), pages())

        composeRule.runOnUiThread { nav.popBackStack() }
        composeRule.waitForIdle()
        composeRule.runOnUiThread { openPenPal("hua") }
        composeRule.waitForIdle()

        assertEquals(listOf("hua"), pages())
    }

    @Test
    fun `the pen pals page opens a pen pal's page, one at a time too`() {
        showList(Screen.PenPals)

        composeRule.runOnUiThread {
            openPenPal("ming")
            openPenPal("hua")
        }
        composeRule.waitForIdle()

        assertEquals(listOf("ming"), pages())
    }
}
