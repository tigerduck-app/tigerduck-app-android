package org.ntust.app.tigerduck.ui.screen.announcements

import android.app.Application
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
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
import org.ntust.app.tigerduck.network.BulletinApiClient
import org.ntust.app.tigerduck.ui.theme.TigerDuckAppTheme
import org.ntust.app.tigerduck.util.AppReturns
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * What the bulletin pages say when the feed is closed to them: signed out on Play, the way to sign
 * in (the iPhone's `BulletinsSignedOutRow`), a bulletin's own page too; refused on F-Droid, that
 * the feed is not available on F-Droid.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en-w400dp-h600dp")
class BulletinClosedFeedTest {

    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val context = RuntimeEnvironment.getApplication()
    private val prefs = AppPreferences(context).apply { announcementApiBaseUrlOverride = "http://127.0.0.1:9/v3" }
    private val sessions = testSessions(context).also { it.school.signedInFrom(MutableStateFlow(false)) }

    /** Every read refused for want of a session, as the backend answers F-Droid once it asks one. */
    private val client = OkHttpClient.Builder()
        .addInterceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(401)
                .message("")
                .body("""{"error":"missing_bearer_token"}""".toResponseBody("application/json".toMediaType()))
                .build()
        }
        .build()

    private fun api(feedsNeedSession: Boolean): BulletinApiClient {
        val tokens = V3TokenStore(context.getSharedPreferences("v3-tokens-closed-feed", Context.MODE_PRIVATE))
        return BulletinApiClient(client, prefs, AuthTokenManager(tokens, client, prefs, "device-1"), feedsNeedSession)
    }

    private var signInsOpened = 0

    private fun list(feedsNeedSession: Boolean) {
        val vm = AnnouncementsViewModel(
            SavedStateHandle(), api(feedsNeedSession), BulletinCache(context), BulletinRepository(),
            BulletinReadStateStore(context), sessions, AppReturns(now = { 0L }, register = {}),
        )
        composeRule.setContent {
            TigerDuckAppTheme(darkTheme = false) {
                AnnouncementsScreen(onOpenBulletin = {}, signedIn = false, onOpenSignInSettings = { signInsOpened++ }, viewModel = vm)
            }
        }
    }

    private fun bulletin(feedsNeedSession: Boolean) {
        val vm = AnnouncementDetailViewModel(
            SavedStateHandle(mapOf("id" to 1)), api(feedsNeedSession), BulletinCache(context), BulletinRepository(),
            BulletinReadStateStore(context), sessions,
        )
        composeRule.setContent {
            TigerDuckAppTheme(darkTheme = false) {
                AnnouncementDetailScreen(browserPreference = "", onBack = {}, onOpenSignInSettings = { signInsOpened++ }, viewModel = vm)
            }
        }
    }

    private fun text(id: Int) = composeRule.activity.getString(id)

    private fun awaitText(id: Int) = composeRule.waitUntil(5_000) {
        composeRule.onAllNodesWithText(text(id)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun assertSaysToSignIn() {
        awaitText(R.string.bulletin_sign_in_required_message)
        composeRule.onNodeWithText(text(R.string.common_not_signed_in)).assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.bulletin_sign_in_required_message)).assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.onboarding_sign_in_button)).performClick()
        assertEquals(1, signInsOpened)
    }

    @Test
    fun `signed out on Play, the list says to sign in, and the button goes there`() {
        list(feedsNeedSession = true)

        assertSaysToSignIn()
    }

    @Test
    fun `signed out on Play, a bulletin's page says to sign in too`() {
        bulletin(feedsNeedSession = true)

        assertSaysToSignIn()
    }

    @Test
    fun `refused on F-Droid, the list says the feed is not available on F-Droid`() {
        list(feedsNeedSession = false)

        awaitText(R.string.sync_fdroid_unavailable_title)
        composeRule.onNodeWithText(text(R.string.sync_fdroid_unavailable_title)).assertIsDisplayed()
    }

    @Test
    fun `refused on F-Droid, a bulletin's page says so too`() {
        bulletin(feedsNeedSession = false)

        awaitText(R.string.sync_fdroid_unavailable_title)
        composeRule.onNodeWithText(text(R.string.sync_fdroid_unavailable_title)).assertIsDisplayed()
    }
}
