package org.ntust.app.tigerduck.ui.screen.weblogin

import android.app.Application
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.ui.screen.announcements.testSessions
import org.ntust.app.tigerduck.util.bare
import org.ntust.app.tigerduck.util.set
import org.ntust.app.tigerduck.weblogin.WebLoginLink
import org.ntust.app.tigerduck.weblogin.WebLoginRequests
import org.ntust.app.tigerduck.weblogin.WebPairingClient
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Who the page approves for, read as it opens: no one signed out, the demo never. Neither sends a
 * thing: the client here is a bare object that would fail on any call.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class WebLoginViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val signedIn = MutableStateFlow(true)
    private val requests = WebLoginRequests()
    private lateinit var sessions: AccountSessions
    private lateinit var viewModel: WebLoginViewModel
    private val link = WebLoginLink.read("https://share.tigerduck.app/WEBLOGIN#aB3_-xYz09QwErTyUiOpAsDfGhJkLzXcVbNm1234567")!!

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        sessions = testSessions(RuntimeEnvironment.getApplication())
        val auth = bare<AuthService>().also { it.set("authState", signedIn) }
        viewModel = WebLoginViewModel(bare<WebPairingClient>(), requests, sessions, auth)
    }

    @After
    fun tearDown() {
        viewModel.viewModelScope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `signed out, a link opens the page that says so`() = runTest(dispatcher) {
        signedIn.value = false
        requests.open(link)
        runCurrent()
        assertEquals(WebLoginStep.NotSignedIn, viewModel.session.value!!.state.value.step)
        assertNull(requests.pending.value)
    }

    @Test
    fun `the demo, signed in as it is, cannot approve`() = runTest(dispatcher) {
        sessions.school.signIns.startDemo()
        requests.scan()
        runCurrent()
        assertEquals(WebLoginStep.Demo, viewModel.session.value!!.state.value.step)
    }

    @Test
    fun `a sign-out of the demo is a sign-out`() = runTest(dispatcher) {
        sessions.school.signIns.startDemo()
        sessions.school.signIns.end()
        signedIn.value = false
        requests.open(link)
        runCurrent()
        assertEquals(WebLoginStep.NotSignedIn, viewModel.session.value!!.state.value.step)
    }

    @Test
    fun `a newer request takes the place of the page on screen, and ending it closes the page`() = runTest(dispatcher) {
        signedIn.value = false
        requests.open(link)
        runCurrent()
        val first = viewModel.session.value
        requests.scan()
        runCurrent()
        assertEquals(false, first === viewModel.session.value)
        viewModel.end()
        assertNull(viewModel.session.value)
    }
}
