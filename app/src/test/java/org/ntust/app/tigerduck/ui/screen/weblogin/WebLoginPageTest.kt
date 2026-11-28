package org.ntust.app.tigerduck.ui.screen.weblogin

import android.app.Application
import androidx.activity.ComponentActivity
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
@Config(application = Application::class)
class WebLoginPageTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val link = WebLoginLink.read("https://share.tigerduck.app/WEBLOGIN#aB3_-xYz09QwErTyUiOpAsDfGhJkLzXcVbNm1234567")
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

    @After
    fun stop() = scope.cancel()

    @Test
    fun `the page shows the number, what is asking and from where, and a map`() {
        composeRule.setContent { WebLoginPage(model(), onClose = {}, onOpenTigerSync = {}) }

        composeRule.onNodeWithText(WebLoginCopy.TITLE).assertExists()
        composeRule.onNodeWithText("0420").assertExists()
        composeRule.onNodeWithText(WebLoginCopy.NUMBER_HINT).assertExists()
        composeRule.onNodeWithText("Chrome on macOS").assertExists()
        composeRule.onNodeWithText("127.0.0.x").assertExists()
        composeRule.onNodeWithText("Taipei, Taipei City, Taiwan").assertExists()
        composeRule.onNodeWithContentDescription(WebLoginCopy.mapOf("Taipei, Taipei City, Taiwan")).assertExists()
        composeRule.onNodeWithText(WebLoginCopy.WARNING).performScrollTo().assertExists()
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
            composeRule.onNodeWithContentDescription(WebLoginCopy.mapOf("Taipei, Taipei City, Taiwan")).assertExists()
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
        composeRule.onNodeWithText(WebLoginCopy.NEWER_REQUEST_WAITING).assertDoesNotExist()

        composeRule.runOnIdle { model.newerRequestWaiting() }
        composeRule.onNodeWithText(WebLoginCopy.NEWER_REQUEST_WAITING).assertExists()
        composeRule.onNodeWithText("0420").assertExists()
    }

    @Test
    fun `no map without a point`() {
        pairings.answer = pairing.copy(client = taipei.copy(latitude = null, longitude = null))
        composeRule.setContent { WebLoginPage(model(), onClose = {}, onOpenTigerSync = {}) }

        composeRule.onNodeWithText("Chrome on macOS").assertExists()
        composeRule.onNodeWithContentDescription(WebLoginCopy.mapOf("Taipei, Taipei City, Taiwan")).assertDoesNotExist()
    }

    @Test
    fun `both buttons are off while the decision is out, so a second tap sends nothing`() {
        composeRule.setContent { WebLoginPage(model(), onClose = {}, onOpenTigerSync = {}) }
        val approve = composeRule.onNodeWithText(WebLoginCopy.APPROVE).performScrollTo()
        approve.assertIsEnabled()

        approve.performClick()
        composeRule.waitForIdle()
        approve.assertIsNotEnabled()
        composeRule.onNodeWithText(WebLoginCopy.DENY).assertIsNotEnabled()
        approve.performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("inspect", "approve"), pairings.calls)

        approved.complete(pairing)
        composeRule.waitForIdle()
        composeRule.onNodeWithText(WebLoginCopy.APPROVED).assertExists()
    }

    @Test
    fun `signed out, the page offers TigerSync's settings and asks nothing`() {
        var opened = 0
        composeRule.setContent { WebLoginPage(model(access = WebLoginAccess.NotSignedIn), onClose = {}, onOpenTigerSync = { opened++ }) }

        composeRule.onNodeWithText(WebLoginCopy.NOT_SIGNED_IN).assertExists()
        composeRule.onNodeWithText(WebLoginCopy.TIGERSYNC_SETTINGS).performClick()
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
        composeRule.onNodeWithText(WebLoginCopy.SCANNER_HINT).assertExists()

        composeRule.runOnIdle { assertEquals(ScanAnswer.TAKEN, scan!!("https://share.tigerduck.app/WEBLOGIN#aB3_-xYz09QwErTyUiOpAsDfGhJkLzXcVbNm1234567")) }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("0420").assertExists()
    }
}
