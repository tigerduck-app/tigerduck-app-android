package org.ntust.app.tigerduck.ui.navigation

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.PenPalPageRoutes
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.PenPalSwitchesViewModel
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A pen pal's page opens from the class table list or the pen pals', one page per tap the list takes. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ClassTablePagesTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var nav: NavHostController

    private fun showList(list: Screen = Screen.ClassTableList) = composeRule.setContent {
        nav = rememberNavController()
        NavHost(nav, startDestination = list.route) {
            composable(list.route) { Text("list") }
            composable(PenPalPageRoutes.PAGE) { entry -> Text("pen pal ${entry.arguments?.getString(PenPalSwitchesViewModel.ARG_ID)}") }
        }
    }

    private fun pages() = nav.currentBackStack.value
        .filter { it.destination.route == PenPalPageRoutes.PAGE }
        .map { it.arguments?.getString(PenPalSwitchesViewModel.ARG_ID) }

    @Test
    fun `a tap the list takes as it gives way opens nothing more, so no page is reused for another pen pal`() {
        showList()

        composeRule.runOnUiThread {
            nav.openPenPal("ming")
            nav.openPenPal("ming")
            nav.openPenPal("hua")
        }
        composeRule.waitForIdle()

        assertEquals(listOf("ming"), pages())

        composeRule.runOnUiThread { nav.popBackStack() }
        composeRule.waitForIdle()
        composeRule.runOnUiThread { nav.openPenPal("hua") }
        composeRule.waitForIdle()

        assertEquals(listOf("hua"), pages())
    }

    @Test
    fun `the pen pal list opens a pen pal's page, one at a time too`() {
        showList(Screen.PenPalList)

        composeRule.runOnUiThread {
            nav.openPenPal("ming")
            nav.openPenPal("hua")
        }
        composeRule.waitForIdle()

        assertEquals(listOf("ming"), pages())
    }
}
