package org.ntust.app.tigerduck.ui.screen.weblogin

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.ui.screen.announcements.testSessions
import org.ntust.app.tigerduck.util.bare
import org.ntust.app.tigerduck.util.set
import org.ntust.app.tigerduck.weblogin.WebLoginCode
import org.ntust.app.tigerduck.weblogin.WebLoginRequests
import org.ntust.app.tigerduck.weblogin.WebPairing
import org.ntust.app.tigerduck.weblogin.WebPairings
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Two activities can be alive at once: the app's own, stopped behind another app, and one a link
 * started in that app's task. A request goes to the one on screen, never to the one behind.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class WebLoginHostTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val requests = WebLoginRequests()
    private val models = mutableListOf<WebLoginViewModel>()

    // Signed out, so a page that opens sends nothing.
    private val pairings = object : WebPairings {
        override suspend fun inspect(code: WebLoginCode, signIn: SignIn): WebPairing = error("no call")
        override suspend fun approve(code: WebLoginCode, signIn: SignIn): WebPairing = error("no call")
        override suspend fun deny(code: WebLoginCode, signIn: SignIn) = error("no call")
    }

    private fun viewModel(): WebLoginViewModel {
        val auth = bare<AuthService>().also { it.set("authState", MutableStateFlow(false)) }
        return WebLoginViewModel(pairings, requests, testSessions(RuntimeEnvironment.getApplication()), auth).also { models += it }
    }

    /** An activity's lifecycle, held where a test puts it. */
    private class Activity(state: Lifecycle.State) : LifecycleOwner {
        val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = state }
        override val lifecycle: Lifecycle get() = registry
    }

    @After
    fun stop() = models.forEach { it.viewModelScope.cancel() }

    @Test
    fun `a request goes to the activity on screen, not to one stopped behind another app`() {
        val behind = viewModel()
        val onScreen = viewModel()
        val stopped = Activity(Lifecycle.State.CREATED)
        val resumed = Activity(Lifecycle.State.RESUMED)
        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides stopped) { WebLoginHost(behind) {} }
            CompositionLocalProvider(LocalLifecycleOwner provides resumed) { WebLoginHost(onScreen) {} }
        }

        composeRule.runOnIdle { requests.scan() }
        composeRule.waitForIdle()

        assertNull(behind.session.value)
        assertNotNull(onScreen.session.value)
    }

    @Test
    fun `a request waits while no activity is on screen, and opens in the first that comes back`() {
        val host = viewModel()
        val activity = Activity(Lifecycle.State.CREATED)
        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides activity) { WebLoginHost(host) {} }
        }

        composeRule.runOnIdle { requests.scan() }
        composeRule.waitForIdle()
        assertNull(host.session.value)
        assertNotNull(requests.pending.value)

        composeRule.runOnIdle { activity.registry.currentState = Lifecycle.State.STARTED }
        composeRule.waitForIdle()
        assertNotNull(host.session.value)
        assertNull(requests.pending.value)
    }
}
