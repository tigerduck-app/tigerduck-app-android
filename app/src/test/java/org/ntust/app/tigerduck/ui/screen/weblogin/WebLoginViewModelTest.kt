package org.ntust.app.tigerduck.ui.screen.weblogin

import android.app.Application
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.AppUrls
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.network.backend.BackendError
import org.ntust.app.tigerduck.network.backend.BackendException
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.ui.screen.announcements.testSessions
import org.ntust.app.tigerduck.util.bare
import org.ntust.app.tigerduck.util.set
import org.ntust.app.tigerduck.weblogin.WebClient
import org.ntust.app.tigerduck.weblogin.WebLoginCode
import org.ntust.app.tigerduck.weblogin.WebLoginLink
import org.ntust.app.tigerduck.weblogin.WebLoginRequests
import org.ntust.app.tigerduck.weblogin.WebPairing
import org.ntust.app.tigerduck.weblogin.WebPairings
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Who the page approves for, read as it opens: no one signed out, the demo never; and what a request
 * does to the page on screen. A made-up client answers each code with its own number.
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
    private val codeA = "A".repeat(43)
    private val codeB = "B".repeat(43)
    private val link = WebLoginLink.read("${AppUrls.WEB}/WEBLOGIN#$codeA")!!
    private val linkB = WebLoginLink.read("${AppUrls.WEB}/WEBLOGIN#$codeB")!!

    /** A1 answers each code with its own number; A2 waits for [approval]. Records which code each call carried. */
    private inner class Pairings : WebPairings {
        val calls = mutableListOf<String>()
        var approval = CompletableDeferred(Unit)
        var inspect: suspend (String) -> WebPairing = { name -> pairingOf(name) }

        private fun nameOf(code: WebLoginCode) = if (code.value == codeA) "A" else "B"

        override suspend fun inspect(code: WebLoginCode, signIn: SignIn): WebPairing {
            calls += "inspect " + nameOf(code)
            return inspect(nameOf(code))
        }

        override suspend fun approve(code: WebLoginCode, signIn: SignIn): WebPairing {
            calls += "approve " + nameOf(code)
            approval.await()
            return pairingOf(nameOf(code))
        }

        override suspend fun deny(code: WebLoginCode, signIn: SignIn) {
            calls += "deny " + nameOf(code)
        }
    }

    private fun pairingOf(name: String) = WebPairing(
        if (name == "A") "1111" else "2222", WebClient(null, null, null, null, null, null, null, null), null, null, null,
    )

    private val pairings = Pairings()

    /** As the host does while its activity is on screen. */
    private fun TestScope.deliver() = backgroundScope.launch { viewModel.takeRequests() }

    private val shownNumber: String?
        get() = (viewModel.session.value?.state?.value?.step as? WebLoginStep.Asking)?.pairing?.confirmationNumber

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        sessions = testSessions(RuntimeEnvironment.getApplication())
        val auth = bare<AuthService>().also { it.set("authState", signedIn) }
        viewModel = WebLoginViewModel(pairings, requests, sessions, auth)
    }

    @After
    fun tearDown() {
        viewModel.viewModelScope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `signed out, a link opens the page that says so`() = runTest(dispatcher) {
        deliver()
        signedIn.value = false
        requests.open(link)
        runCurrent()
        assertEquals(WebLoginStep.NotSignedIn, viewModel.session.value!!.state.value.step)
        assertNull(requests.pending.value)
    }

    @Test
    fun `the demo, signed in as it is, cannot approve`() = runTest(dispatcher) {
        deliver()
        sessions.school.signIns.startDemo()
        requests.scan()
        runCurrent()
        assertEquals(WebLoginStep.Demo, viewModel.session.value!!.state.value.step)
    }

    @Test
    fun `a sign-out of the demo is a sign-out`() = runTest(dispatcher) {
        deliver()
        sessions.school.signIns.startDemo()
        sessions.school.signIns.end()
        signedIn.value = false
        requests.open(link)
        runCurrent()
        assertEquals(WebLoginStep.NotSignedIn, viewModel.session.value!!.state.value.step)
    }

    @Test
    fun `a link while a pairing is on screen waits, and the decision goes to the pairing shown`() = runTest(dispatcher) {
        deliver()
        requests.open(link)
        runCurrent()
        val first = viewModel.session.value
        assertEquals("1111", shownNumber)

        requests.open(linkB)
        runCurrent()
        // The page the student is reading stays, with its number.
        assertSame(first, viewModel.session.value)
        assertEquals("1111", shownNumber)
        viewModel.session.value!!.approve()
        runCurrent()
        assertEquals(listOf("inspect A", "approve A"), pairings.calls)

        // Closed, the page gives way to the link that waited.
        viewModel.end()
        runCurrent()
        assertEquals("2222", shownNumber)
        assertEquals(listOf("inspect A", "approve A", "inspect B"), pairings.calls)
    }

    @Test
    fun `a link while a decision is out waits for it, and the decision lands on its own pairing`() = runTest(dispatcher) {
        deliver()
        pairings.approval = CompletableDeferred()
        requests.open(link)
        runCurrent()
        val first = viewModel.session.value!!
        first.approve()
        runCurrent()

        requests.open(linkB)
        runCurrent()
        assertSame(first, viewModel.session.value)
        pairings.approval.complete(Unit)
        runCurrent()
        assertEquals(WebLoginStep.Approved, first.state.value.step)
        assertEquals(listOf("inspect A", "approve A"), pairings.calls)

        viewModel.end()
        runCurrent()
        assertEquals("2222", shownNumber)
    }

    @Test
    fun `the same link again, while its page checks it or shows it, is that page and opens nothing more`() = runTest(dispatcher) {
        deliver()
        val answer = CompletableDeferred<Unit>()
        pairings.inspect = { name ->
            answer.await()
            pairingOf(name)
        }
        requests.open(link)
        runCurrent()
        val page = viewModel.session.value!!
        assertEquals(WebLoginStep.Loading, page.state.value.step)

        // Tapped again while A1 is out, and again once the number is shown.
        requests.open(WebLoginLink.read("${AppUrls.WEB}/WEBLOGIN#$codeA")!!)
        runCurrent()
        answer.complete(Unit)
        runCurrent()
        assertEquals("1111", shownNumber)
        requests.open(link)
        runCurrent()

        assertSame(page, viewModel.session.value)
        assertEquals(false, page.state.value.newerWaiting)
        page.approve()
        runCurrent()
        assertEquals(WebLoginStep.Approved, page.state.value.step)

        // Done leaves nothing behind, and A1 went out once.
        viewModel.end()
        runCurrent()
        assertNull(viewModel.session.value)
        assertEquals(listOf("inspect A", "approve A"), pairings.calls)
    }

    @Test
    fun `a request shown at once drops an older one that waited, so the newest wins`() = runTest(dispatcher) {
        deliver()
        requests.open(link)
        runCurrent()
        requests.open(linkB)
        runCurrent()
        viewModel.session.value!!.approve()
        runCurrent()
        assertEquals(WebLoginStep.Approved, viewModel.session.value!!.state.value.step)

        // A's page holds no pairing now: the Settings scanner takes its place at once.
        requests.scan()
        runCurrent()
        assertEquals(WebLoginStep.Scanning, viewModel.session.value!!.state.value.step)

        // Closed, it leaves nothing behind: B was passed over for a newer request.
        viewModel.end()
        runCurrent()
        assertNull(viewModel.session.value)
        assertEquals(listOf("inspect A", "approve A"), pairings.calls)
    }

    @Test
    fun `a page with no pairing on it gives way to a link at once`() = runTest(dispatcher) {
        deliver()
        pairings.inspect = { name -> if (name == "A") throw BackendException(BackendError(409, "pairing_expired"), "x") else pairingOf(name) }
        requests.open(link)
        runCurrent()
        assertEquals(WebLoginStep.Ended(WebLoginEnd.EXPIRED), viewModel.session.value!!.state.value.step)

        requests.open(linkB)
        runCurrent()
        assertEquals("2222", shownNumber)
    }

    @Test
    fun `a newer request takes the place of the page on screen, and ending it closes the page`() = runTest(dispatcher) {
        deliver()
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
