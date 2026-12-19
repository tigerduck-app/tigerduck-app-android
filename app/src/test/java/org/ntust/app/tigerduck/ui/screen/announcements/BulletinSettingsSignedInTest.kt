package org.ntust.app.tigerduck.ui.screen.announcements

import android.app.Application
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.auth.AuthTokenManager
import org.ntust.app.tigerduck.data.BulletinReadStateStore
import org.ntust.app.tigerduck.data.BulletinRepository
import org.ntust.app.tigerduck.data.cache.BulletinCache
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.V3TokenStore
import org.ntust.app.tigerduck.debug.DebugFixtureStore
import org.ntust.app.tigerduck.network.BulletinApiClient
import org.ntust.app.tigerduck.notification.SystemPermissions
import org.ntust.app.tigerduck.push.BulletinPushSwitch
import org.ntust.app.tigerduck.push.PushApiClient
import org.ntust.app.tigerduck.ui.component.FlashRequests
import org.ntust.app.tigerduck.ui.component.Flashing
import org.ntust.app.tigerduck.ui.component.LocalOpenPageSettings
import org.ntust.app.tigerduck.ui.component.PageSettings
import org.ntust.app.tigerduck.ui.navigation.popIfTop
import org.ntust.app.tigerduck.util.AppReturns
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The backend keeps bulletin subscriptions only for a signed-in account (backend #89), so their
 * settings are offered, and stay open, only while one is.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class BulletinSettingsSignedInTest {

    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val context = RuntimeEnvironment.getApplication()
    private val prefs = AppPreferences(context).apply { announcementApiBaseUrlOverride = "http://127.0.0.1:9/v3" }
    private val cache = BulletinCache(context)

    private val client = OkHttpClient.Builder()
        .addInterceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(503)
                .message("Unavailable")
                .body("{}".toResponseBody("application/json".toMediaType()))
                .build()
        }
        .build()

    private fun api(): BulletinApiClient {
        val tokens = V3TokenStore(context.getSharedPreferences("v3-tokens-test", Context.MODE_PRIVATE))
        return BulletinApiClient(client, prefs, AuthTokenManager(tokens, client, prefs, "device-1"))
    }

    // The device's bulletin push switch, which the busy backend here never changes.
    private fun push(): BulletinPushSwitch {
        val tokens = V3TokenStore(context.getSharedPreferences("v3-tokens-test", Context.MODE_PRIVATE))
        return BulletinPushSwitch(context, { "device-1" }, PushApiClient(client, prefs, AuthTokenManager(tokens, client, prefs, "device-1")))
    }

    private fun announcements(signedIn: Boolean) {
        val vm = AnnouncementsViewModel(
            SavedStateHandle(), api(), cache, BulletinRepository(), BulletinReadStateStore(context),
            testSessions(context),
            AppReturns(now = { 0L }, register = {}),
        )
        composeRule.setContent {
            CompositionLocalProvider(LocalOpenPageSettings provides { opened += it }) {
                MaterialTheme {
                    AnnouncementsScreen(onOpenBulletin = {}, signedIn = signedIn, onOpenSignInSettings = {}, viewModel = vm)
                }
            }
        }
        composeRule.waitForIdle()
    }

    private val opened = mutableListOf<PageSettings>()

    private fun menus() = composeRule
        .onAllNodesWithContentDescription(context.getString(R.string.action_more_actions))
        .fetchSemanticsNodes().size

    @Test
    fun `signed out, the bulletins page offers no push settings, nor a menu`() {
        announcements(signedIn = false)

        assertEquals(0, menus())
    }

    @Test
    fun `signed in, the bulletins menu holds only Settings, which opens the push settings`() {
        announcements(signedIn = true)

        assertEquals(1, menus())
        composeRule.onNodeWithContentDescription(context.getString(R.string.action_more_actions)).performClick()
        composeRule.onNodeWithText(context.getString(R.string.action_settings)).performClick()
        assertEquals(listOf(PageSettings.BULLETINS), opened)
    }

    private fun settingsPage(signedIn: Boolean): Int {
        var closed = 0
        val vm = SubscriptionSettingsViewModel(api(), BulletinRepository(), SystemPermissions(context), testSessions(context).school, push())
        composeRule.setContent {
            MaterialTheme { SubscriptionSettingsScreen(signedIn = signedIn, onBack = { closed++ }, viewModel = vm) }
        }
        composeRule.waitForIdle()
        return closed
    }

    @Test
    fun `sent to the push settings by a search result, the page flashes where they are`() {
        val push = context.getString(R.string.bulletin_push_settings_header)
        val vm = SubscriptionSettingsViewModel(api(), BulletinRepository(), SystemPermissions(context), testSessions(context).school, push())
        composeRule.mainClock.autoAdvance = false
        FlashRequests.request(push)
        composeRule.setContent { MaterialTheme { SubscriptionSettingsScreen(signedIn = true, onBack = {}, viewModel = vm) } }
        // The device's bulletin push switch, or on F-Droid, which has no push, the notice that says so.
        val shown = listOf(R.string.bulletin_push_status_label, R.string.bulletin_fdroid_no_push_title).map(context::getString)
        var flashed = false
        repeat(15) {
            composeRule.mainClock.advanceTimeBy(100)
            composeRule.waitForIdle()
            flashed = flashed || shown.any { text ->
                composeRule.onAllNodes((hasText(text) or hasAnyDescendant(hasText(text))) and SemanticsMatcher.keyIsDefined(Flashing))
                    .fetchSemanticsNodes().isNotEmpty()
            }
        }
        FlashRequests.clear()
        assertTrue(flashed)
    }

    @Test
    fun `the push settings close once the account signs out`() {
        assertEquals(1, settingsPage(signedIn = false))
    }

    @Test
    fun `the push settings stay open while signed in`() {
        assertEquals(0, settingsPage(signedIn = true))
    }

    /**
     * Signed out while another page was over the settings, as on another tab: nothing closes
     * under that page, and the settings close once they are back on top. As the app wires it,
     * the settings pop only themselves ([popIfTop]).
     */
    @Test
    fun `signed out under another page, the push settings close once back on top`() {
        var signedIn by mutableStateOf(true)
        lateinit var nav: NavHostController
        val vm = SubscriptionSettingsViewModel(api(), BulletinRepository(), SystemPermissions(context), testSessions(context).school, push())
        composeRule.setContent {
            nav = rememberNavController()
            MaterialTheme {
                NavHost(nav, startDestination = "bulletins") {
                    composable("bulletins") { Text("bulletins") }
                    composable("settings") { entry ->
                        SubscriptionSettingsScreen(signedIn = signedIn, onBack = { nav.popIfTop(entry) }, viewModel = vm)
                    }
                    composable("other") { Text("other") }
                }
            }
        }
        composeRule.runOnIdle { nav.navigate("settings") }
        composeRule.runOnIdle { nav.navigate("other") }

        composeRule.runOnIdle { signedIn = false }
        composeRule.waitForIdle()
        assertEquals("other", nav.currentDestination?.route)

        composeRule.runOnIdle { nav.popBackStack() }
        composeRule.waitForIdle()
        assertEquals("bulletins", nav.currentDestination?.route)
    }

    /** Signed out while the settings are open on top, as from a sign-in expiring: they close, once. */
    @Test
    fun `signed out while open on top, the push settings close once`() {
        var signedIn by mutableStateOf(true)
        var closes = 0
        lateinit var nav: NavHostController
        val vm = SubscriptionSettingsViewModel(api(), BulletinRepository(), SystemPermissions(context), testSessions(context).school, push())
        composeRule.setContent {
            nav = rememberNavController()
            MaterialTheme {
                NavHost(nav, startDestination = "bulletins") {
                    composable("bulletins") { Text("bulletins") }
                    composable("settings") { entry ->
                        SubscriptionSettingsScreen(
                            signedIn = signedIn,
                            onBack = {
                                closes++
                                nav.popIfTop(entry)
                            },
                            viewModel = vm,
                        )
                    }
                }
            }
        }
        composeRule.runOnIdle { nav.navigate("settings") }
        composeRule.waitForIdle()
        assertEquals("settings", nav.currentDestination?.route)

        composeRule.runOnIdle { signedIn = false }
        composeRule.waitForIdle()

        assertEquals("bulletins", nav.currentDestination?.route)
        assertEquals(1, closes)
    }
}
