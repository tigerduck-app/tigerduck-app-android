package org.ntust.app.tigerduck.ui.navigation

import android.app.Application
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import dagger.hilt.internal.GeneratedComponent
import dagger.hilt.internal.GeneratedComponentManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.ui.haptics.Haptics
import org.robolectric.annotation.Config
import org.robolectric.RobolectricTestRunner

/**
 * The tabs' long presses on the real bottom bar (#892, iOS tigerduck-app#1138): the class table
 * tab's opens its switcher, Home's a menu with Scan and More's one with Settings, each offered to
 * TalkBack under its own label; a tap is still the tab's.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TabLongPressTest.App::class)
class TabLongPressTest {
    /** A plain Application, but for the haptic a long press asks its preferences for. */
    class App : Application(), GeneratedComponentManager<Any> {
        private val component by lazy {
            object : Haptics.PrefsEntryPoint, GeneratedComponent {
                override fun appPreferences() = AppPreferences(this@App)
            }
        }

        override fun generatedComponent(): Any = component
    }

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val tabTap = TabTap()
    private val leaveGuard = LeaveGuard()
    private lateinit var navController: NavHostController
    private var tabs by mutableStateOf(listOf(AppFeature.HOME, AppFeature.CLASS_TABLE, AppFeature.LIBRARY, AppFeature.MORE))
    private var scans = 0
    private var switcherOpened = 0

    private fun text(id: Int) = composeRule.activity.getString(id)

    private fun tab(feature: AppFeature): SemanticsNodeInteraction =
        // The bar shows each tab's label, which stands for its icon.
        composeRule.onNodeWithText(text(feature.shortDisplayNameRes))

    private val routes get() = navController.currentBackStack.value.mapNotNull { it.destination.route }

    @Before
    fun showBar() {
        composeRule.setContent {
            navController = rememberNavController()
            val goToTab: (String) -> Unit = { navController.navigateToTab(it, firstTab = Screen.Home.route, tabTap) }
            Column {
                NavHost(navController, startDestination = Screen.Home.route, modifier = Modifier.weight(1f)) {
                    listOf(Screen.Home, Screen.ClassTable, Screen.Library, Screen.More, Screen.Settings, Screen.LanguagePicker)
                        .forEach { composable(it.route) {} }
                }
                BottomTabBar(
                    navController = navController,
                    tabs = tabs,
                    switcher = emptyList(),
                    switcherOpen = false,
                    leaveGuard = leaveGuard,
                    actions = TabBarActions(
                        openTab = goToTab,
                        showSwitcher = { if (it) switcherOpened++ },
                        chooseClassTable = {},
                        classTableDoubleTapped = { false },
                        scan = { scans++ },
                        openSettings = { navController.openSettingsOnMore(goToTab) },
                    ),
                )
            }
        }
    }

    private fun step(action: NavHostController.() -> Unit) {
        composeRule.runOnIdle { navController.action() }
        composeRule.waitForIdle()
    }

    private fun longPress(feature: AppFeature) {
        tab(feature).performTouchInput { longClick() }
        composeRule.waitForIdle()
    }

    /** [feature]'s long press, then the one row of its menu. */
    private fun longPressAndPick(feature: AppFeature) {
        longPress(feature)
        pick(feature)
    }

    private fun pick(feature: AppFeature) {
        composeRule.onNodeWithText(text(if (feature == AppFeature.HOME) R.string.action_scan else R.string.feature_settings)).performClick()
        composeRule.waitForIdle()
    }

    private fun tapOutsideMenu() {
        val menu = composeRule.onNode(isPopup()).fetchSemanticsNode().root as ViewRootForTest
        composeRule.runOnIdle {
            val now = SystemClock.uptimeMillis()
            menu.view.rootView.dispatchTouchEvent(MotionEvent.obtain(now, now, MotionEvent.ACTION_OUTSIDE, 0f, 0f, 0))
        }
    }

    private fun longClickLabel(feature: AppFeature): String? =
        tab(feature).fetchSemanticsNode().config.getOrElseNullable(SemanticsActions.OnLongClick) { null }?.label

    @Test
    fun `a long press on Home or More only opens a menu, which goes with nothing done when put away, as iOS`() {
        for ((feature, action) in listOf(AppFeature.HOME to R.string.action_scan, AppFeature.MORE to R.string.feature_settings)) {
            longPress(feature)
            composeRule.onNodeWithText(text(action)).assertExists()

            tapOutsideMenu()
            composeRule.waitForIdle()
            composeRule.onNodeWithText(text(action)).assertDoesNotExist()
        }
        assertEquals(0, scans)
        assertEquals(listOf(Screen.Home.route), routes)
    }

    @Test
    fun `TalkBack offers each tab's long press under its own label, and none on a tab without one`() {
        assertEquals(text(R.string.action_scan), longClickLabel(AppFeature.HOME))
        assertEquals(text(R.string.a11y_class_table_switch), longClickLabel(AppFeature.CLASS_TABLE))
        assertEquals(text(R.string.feature_settings), longClickLabel(AppFeature.MORE))
        assertFalse(tab(AppFeature.LIBRARY).fetchSemanticsNode().config.contains(SemanticsActions.OnLongClick))
    }

    @Test
    fun `Scan in Home's long press opens the scanner over the page on screen, and letting go opens no tab`() {
        step { navigateToTab(Screen.Library.route, firstTab = Screen.Home.route, tabTap) }

        longPressAndPick(AppFeature.HOME)

        assertEquals(1, scans)
        assertEquals(listOf(Screen.Home.route, Screen.Library.route), routes)
    }

    @Test
    fun `TalkBack's long click on Home opens the scanner too`() {
        tab(AppFeature.HOME).performSemanticsAction(SemanticsActions.OnLongClick)
        composeRule.waitForIdle()
        pick(AppFeature.HOME)

        assertEquals(1, scans)
    }

    @Test
    fun `More's long press opens Settings on the More tab, as iOS opens it`() {
        longPressAndPick(AppFeature.MORE)

        assertEquals(listOf(Screen.Home.route, Screen.More.route, Screen.Settings.route), routes)
    }

    @Test
    fun `More's long press opens Settings once, with Settings on top already`() {
        longPressAndPick(AppFeature.MORE)
        val settings = navController.currentBackStackEntry?.id

        longPressAndPick(AppFeature.MORE)
        tab(AppFeature.MORE).performSemanticsAction(SemanticsActions.OnLongClick)
        composeRule.waitForIdle()
        pick(AppFeature.MORE)

        // The same page, not one opened again in its place.
        assertEquals(settings, navController.currentBackStackEntry?.id)
        assertEquals(listOf(Screen.Home.route, Screen.More.route, Screen.Settings.route), routes)
    }

    @Test
    fun `More's long press from Settings opened over another page leaves it as it is`() {
        // As the signed-out lock opens Settings over the page it is on.
        step { navigate(Screen.Settings.route) }

        longPressAndPick(AppFeature.MORE)

        assertEquals(listOf(Screen.Home.route, Screen.Settings.route), routes)
    }

    @Test
    fun `More's long press from a page over Settings, or another More page, goes back to Settings`() {
        step { navigateToTab(Screen.More.route, firstTab = Screen.Home.route, tabTap) }
        step { navigate(Screen.Settings.route) }
        step { navigate(Screen.LanguagePicker.route) }

        longPressAndPick(AppFeature.MORE)
        assertEquals(listOf(Screen.Home.route, Screen.More.route, Screen.Settings.route), routes)

        step { navigateToTab(Screen.More.route, firstTab = Screen.Home.route, tabTap) }
        step { navigate(Screen.Library.route) }
        longPressAndPick(AppFeature.MORE)
        assertEquals(listOf(Screen.Home.route, Screen.More.route, Screen.Settings.route), routes)
    }

    @Test
    fun `a link that opens another page puts the menu away`() {
        longPress(AppFeature.HOME)
        composeRule.onNodeWithText(text(R.string.action_scan)).assertExists()

        step { navigate(Screen.LanguagePicker.route) }

        composeRule.onNodeWithText(text(R.string.action_scan)).assertDoesNotExist()
        assertEquals(0, scans)
    }

    /** A page that asks before it is left, as a mail being written does, over Home; to be called once it lets go. */
    private fun askingPage(): () -> Unit {
        step { navigate(Screen.LanguagePicker.route) }
        val page = checkNotNull(navController.currentBackStackEntry)
        val held = HeldMove()
        leaveGuard.register { proceed -> held.ask(proceed, left = false, cannotLeave = false, nothingToLose = false) }
        return { held.release { navController.popIfTop(page) } }
    }

    @Test
    fun `Home's long press asks a page that asks first, which closes as it lets go, under the scanner`() {
        val letGo = askingPage()

        longPressAndPick(AppFeature.HOME)
        assertEquals(0, scans)

        // Saved or discarded: the page goes, rather than stay open under the scanner, done with.
        letGo()
        composeRule.waitForIdle()
        assertEquals(1, scans)
        assertEquals(listOf(Screen.Home.route), routes)
    }

    @Test
    fun `Home's long press over a page with nothing to lose leaves it under the scanner`() {
        step { navigate(Screen.LanguagePicker.route) }
        leaveGuard.register { proceed -> proceed() }

        longPressAndPick(AppFeature.HOME)

        assertEquals(1, scans)
        assertEquals(listOf(Screen.Home.route, Screen.LanguagePicker.route), routes)
    }

    @Test
    fun `More's long press asks a page that asks first`() {
        val letGo = askingPage()

        longPressAndPick(AppFeature.MORE)
        assertEquals(listOf(Screen.Home.route, Screen.LanguagePicker.route), routes)

        letGo()
        composeRule.waitForIdle()
        assertEquals(listOf(Screen.Home.route, Screen.More.route, Screen.Settings.route), routes)
    }

    @Test
    fun `More's long press on the More page keeps it as it was, under Settings, as its gear does`() {
        step { navigateToTab(Screen.More.route, firstTab = Screen.Home.route, tabTap) }
        val more = navController.currentBackStackEntry?.id

        longPressAndPick(AppFeature.MORE)

        assertEquals(listOf(Screen.Home.route, Screen.More.route, Screen.Settings.route), routes)
        assertEquals(more, navController.getBackStackEntry(Screen.More.route).id)
    }

    @Test
    fun `after the tabs are reordered, each tab's long press is still its own`() {
        tabs = listOf(AppFeature.CLASS_TABLE, AppFeature.HOME, AppFeature.LIBRARY, AppFeature.MORE)
        composeRule.waitForIdle()
        // The first place's touches are heard once, by the class table tab.
        tab(AppFeature.CLASS_TABLE).performTouchInput { click() }
        composeRule.waitForIdle()

        tabs = listOf(AppFeature.HOME, AppFeature.CLASS_TABLE, AppFeature.LIBRARY, AppFeature.MORE)
        composeRule.waitForIdle()
        longPressAndPick(AppFeature.HOME)

        assertEquals(1, scans)
        assertEquals(0, switcherOpened)
    }

    @Test
    fun `a tap is still the tab's tap, and the class table tab's long press still opens its switcher`() {
        tab(AppFeature.MORE).performTouchInput { click() }
        composeRule.waitForIdle()
        longPress(AppFeature.CLASS_TABLE)

        assertEquals(listOf(Screen.Home.route, Screen.More.route), routes)
        assertEquals(0, scans)
        assertEquals(1, switcherOpened)
    }
}
