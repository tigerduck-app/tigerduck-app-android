package org.ntust.app.tigerduck.ui.screen.weblogin

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.AppUrls
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableImportModel.ScanAnswer
import org.ntust.app.tigerduck.weblogin.WebClient
import org.ntust.app.tigerduck.weblogin.WebLoginCode
import org.ntust.app.tigerduck.weblogin.WebLoginLink
import org.ntust.app.tigerduck.weblogin.WebPairing
import org.ntust.app.tigerduck.weblogin.WebPairings
import org.ntust.app.tigerduck.weblogin.map.MapArea
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList

/** The sign-in page as the student sees it: what it shows, and its buttons while a decision is out. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en")
class WebLoginPageTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val link = WebLoginLink.read("${AppUrls.WEB}/WEBLOGIN#aB3_-xYz09QwErTyUiOpAsDfGhJkLzXcVbNm1234567")
    private val taipei = WebClient("Chrome", "macOS", "Taipei", "Taipei City", "TW", 25.0, 121.5, "127.0.0.0/24")

    // No end given, so no countdown runs under the test's clock.
    private val pairing = WebPairing("0420", taipei, null, null, null)
    private val approved = CompletableDeferred<WebPairing>()

    private val pairings = object : WebPairings {
        val calls = mutableListOf<String>()
        var answer = pairing

        override suspend fun inspect(code: WebLoginCode, signIn: SignIn): WebPairing = answer.also { calls += "inspect" }

        override suspend fun approve(code: WebLoginCode, signIn: SignIn): WebPairing {
            calls += "approve"
            return approved.await()
        }

        override suspend fun deny(code: WebLoginCode, signIn: SignIn) {
            calls += "deny"
        }
    }

    private fun model(access: WebLoginAccess = WebLoginAccess.SignedIn(SignInSeries().current), opened: WebLoginLink? = link) =
        WebLoginModel(pairings, access, scope, opened, elapsedMs = { 0L })

    private fun text(@StringRes id: Int, vararg args: Any) = composeRule.activity.getString(id, *args)
    private fun chromeOnMacOs() = text(R.string.web_login_browser_on_system, "Chrome", "macOS")
    private fun taipeiPlace() = "Taipei, Taipei City, ${text(R.string.web_login_country_taiwan)}"

    @After
    fun stop() = scope.cancel()

    @Test
    fun `the page shows the number, what is asking and from where, and a map`() {
        composeRule.setContent { WebLoginPage(model(), onClose = {}, onOpenTigerSync = {}) }

        composeRule.onNodeWithText(text(R.string.web_login_title)).assertExists()
        composeRule.onNodeWithText("0420").assertExists()
        composeRule.onNodeWithText(text(R.string.web_login_number_hint)).assertExists()
        composeRule.onNodeWithText(chromeOnMacOs()).assertExists()
        composeRule.onNodeWithText("127.0.0.x").assertExists()
        composeRule.onNodeWithText(taipeiPlace()).assertExists()
        composeRule.onNodeWithContentDescription(text(R.string.web_login_map, taipeiPlace())).assertExists()
        composeRule.onNodeWithText(text(R.string.web_login_warning)).performScrollTo().assertExists()
    }

    @Test
    @Config(qualifiers = "zh-rTW")
    fun `the page is in the app's language, with Taiwan by the page's own name`() {
        composeRule.setContent { WebLoginPage(model(), onClose = {}, onOpenTigerSync = {}) }

        composeRule.onNodeWithText(text(R.string.web_login_title)).assertExists()
        composeRule.onNodeWithText(text(R.string.web_login_device)).assertExists()
        composeRule.onNodeWithText(chromeOnMacOs()).assertExists()
        composeRule.onNodeWithText(taipeiPlace()).assertExists()
        composeRule.onNodeWithText(text(R.string.web_login_approve)).performScrollTo().assertExists()
    }

    @Test
    fun `the page draws its map from the app's own outlines, and nothing goes out for it`() {
        WebLoginMaps.forget()
        // Every HTTP stack on the JVM asks the proxy selector where to connect: none may be asked.
        val asked = CopyOnWriteArrayList<URI>()
        val previous = ProxySelector.getDefault()
        ProxySelector.setDefault(object : ProxySelector() {
            override fun select(uri: URI): List<Proxy> {
                asked += uri
                throw IOException("no network in this test: $uri")
            }

            override fun connectFailed(uri: URI, address: SocketAddress, e: IOException) = Unit
        })
        try {
            composeRule.setContent { WebLoginPage(model(), onClose = {}, onOpenTigerSync = {}) }
            composeRule.onNodeWithContentDescription(text(R.string.web_login_map, taipeiPlace())).assertExists()
            composeRule.waitUntil(5_000) { WebLoginMaps.cached(MapArea.TAIWAN) != null }
            composeRule.waitForIdle()
        } finally {
            ProxySelector.setDefault(previous)
        }
        assertTrue(WebLoginMaps.cached(MapArea.TAIWAN)!!.isNotEmpty())
        assertEquals(emptyList<URI>(), asked)
        // The backend heard A1 alone: the map asked it nothing.
        assertEquals(listOf("inspect"), pairings.calls)
    }

    @Test
    fun `a request that came meanwhile is said to wait, over the pairing still shown`() {
        val model = model()
        composeRule.setContent { WebLoginPage(model, onClose = {}, onOpenTigerSync = {}) }
        composeRule.onNodeWithText(text(R.string.web_login_newer_request_waiting)).assertDoesNotExist()

        composeRule.runOnIdle { model.newerRequestWaiting() }
        composeRule.onNodeWithText(text(R.string.web_login_newer_request_waiting)).assertExists()
        composeRule.onNodeWithText("0420").assertExists()
    }

    @Test
    fun `no map without a point`() {
        pairings.answer = pairing.copy(client = taipei.copy(latitude = null, longitude = null))
        composeRule.setContent { WebLoginPage(model(), onClose = {}, onOpenTigerSync = {}) }

        composeRule.onNodeWithText(chromeOnMacOs()).assertExists()
        composeRule.onNodeWithContentDescription(text(R.string.web_login_map, taipeiPlace())).assertDoesNotExist()
    }

    @Test
    fun `both buttons are off while the decision is out, so a second tap sends nothing`() {
        composeRule.setContent { WebLoginPage(model(), onClose = {}, onOpenTigerSync = {}) }
        val approve = composeRule.onNodeWithText(text(R.string.web_login_approve)).performScrollTo()
        approve.assertIsEnabled()

        approve.performClick()
        composeRule.waitForIdle()
        approve.assertIsNotEnabled()
        composeRule.onNodeWithText(text(R.string.web_login_deny)).assertIsNotEnabled()
        approve.performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("inspect", "approve"), pairings.calls)

        approved.complete(pairing)
        composeRule.waitForIdle()
        composeRule.onNodeWithText(text(R.string.web_login_approved)).assertExists()
    }

    @Test
    fun `signed out, the page offers TigerSync's settings and asks nothing`() {
        var opened = 0
        composeRule.setContent { WebLoginPage(model(access = WebLoginAccess.NotSignedIn), onClose = {}, onOpenTigerSync = { opened++ }) }

        composeRule.onNodeWithText(text(R.string.web_login_not_signed_in)).assertExists()
        composeRule.onNodeWithText(text(R.string.web_login_tigersync_settings)).performClick()
        assertEquals(1, opened)
        assertEquals(emptyList<String>(), pairings.calls)
    }

    @Test
    fun `the scanner hands a sign-in code it reads to the page`() {
        var scan: ((String) -> ScanAnswer)? = null
        val model = model(opened = null)
        composeRule.setContent {
            WebLoginPage(model, onClose = {}, onOpenTigerSync = {}, camera = { onScanned, _, _ -> scan = onScanned })
        }
        composeRule.onNodeWithText(text(R.string.web_login_scanner_hint)).assertExists()

        composeRule.runOnIdle { assertEquals(ScanAnswer.TAKEN, scan!!("${AppUrls.WEB}/WEBLOGIN#aB3_-xYz09QwErTyUiOpAsDfGhJkLzXcVbNm1234567")) }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("0420").assertExists()
    }
}
