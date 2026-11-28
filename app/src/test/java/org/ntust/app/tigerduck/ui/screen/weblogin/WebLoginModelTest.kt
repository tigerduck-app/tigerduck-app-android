@file:OptIn(ExperimentalCoroutinesApi::class)

package org.ntust.app.tigerduck.ui.screen.weblogin

import android.app.Application
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.auth.NotSignedInException
import org.ntust.app.tigerduck.network.backend.BackendError
import org.ntust.app.tigerduck.network.backend.BackendException
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableImportModel.ScanAnswer
import org.ntust.app.tigerduck.weblogin.WebClient
import org.ntust.app.tigerduck.weblogin.WebLoginCode
import org.ntust.app.tigerduck.weblogin.WebLoginLink
import org.ntust.app.tigerduck.weblogin.WebPairing
import org.ntust.app.tigerduck.weblogin.WebPairingFormatException
import org.ntust.app.tigerduck.weblogin.WebPairings
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.io.IOException

/**
 * One sign-in on the phone, over a made-up backend: A1's answer to judge, one decision sent once,
 * every way it can end, the countdown, and who may approve at all.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class WebLoginModelTest {
    private val code = "aB3_-xYz09QwErTyUiOpAsDfGhJkLzXcVbNm1234567"
    private val link = "https://share.tigerduck.app/WEBLOGIN#$code"
    private val signIn = SignInSeries().current
    private val taipei = WebClient("Chrome", "macOS", "Taipei", "Taipei City", "TW", 25.0, 121.5, "127.0.0.0/24")
    private val pairing = WebPairing("0420", taipei, null, null, expiresIn = 120)

    /** A1 to A3, each answering what the test sets, and recording what was asked under whose sign-in. */
    private inner class Pairings : WebPairings {
        val calls = mutableListOf<String>()
        var inspect: suspend () -> WebPairing = { pairing }
        var approve: suspend () -> WebPairing = { pairing }
        var deny: suspend () -> Unit = {}

        private fun record(name: String, code: WebLoginCode, signIn: SignIn) {
            assertEquals(this@WebLoginModelTest.code, code.value)
            assertEquals(this@WebLoginModelTest.signIn, signIn)
            calls += name
        }

        override suspend fun inspect(code: WebLoginCode, signIn: SignIn): WebPairing {
            record("inspect", code, signIn)
            return inspect()
        }

        override suspend fun approve(code: WebLoginCode, signIn: SignIn): WebPairing {
            record("approve", code, signIn)
            return approve()
        }

        override suspend fun deny(code: WebLoginCode, signIn: SignIn) {
            record("deny", code, signIn)
            deny()
        }
    }

    private val pairings = Pairings()

    private fun TestScope.model(
        access: WebLoginAccess = WebLoginAccess.SignedIn(signIn),
        opened: String? = link,
    ) = WebLoginModel(
        pairings, access, backgroundScope, opened?.let { WebLoginLink.read(it) }, elapsedMs = { testScheduler.currentTime },
    ).also { runCurrent() }

    private val WebLoginModel.step get() = state.value.step

    private fun refusal(status: Int, code: String?, detail: String = "") =
        BackendException(BackendError(status, code), "refused $detail")

    @Test
    fun `a link asks what is signing in, then approving signs it in`() = runTest {
        val model = model()
        assertEquals(WebLoginStep.Asking(pairing, secondsLeft = 120), model.step)

        model.approve()
        runCurrent()

        assertEquals(WebLoginStep.Approved, model.step)
        assertEquals(listOf("inspect", "approve"), pairings.calls)
    }

    @Test
    fun `denying refuses it`() = runTest {
        val model = model()
        model.deny()
        runCurrent()

        assertEquals(WebLoginStep.Denied, model.step)
        assertEquals(listOf("inspect", "deny"), pairings.calls)
    }

    @Test
    fun `the page waits while A1 is out`() = runTest {
        val answer = CompletableDeferred<WebPairing>()
        pairings.inspect = { answer.await() }
        val model = model()
        assertEquals(WebLoginStep.Loading, model.step)

        answer.complete(pairing)
        runCurrent()
        assertEquals(WebLoginStep.Asking(pairing, secondsLeft = 120), model.step)
    }

    @Test
    fun `each of the pairing's ends has its own page, on A1 or on a decision`() = runTest {
        val ends = mapOf(
            "pairing_expired" to WebLoginEnd.EXPIRED,
            "pairing_used" to WebLoginEnd.USED,
            "pairing_cancelled" to WebLoginEnd.CANCELLED,
            "pairing_denied" to WebLoginEnd.DENIED,
            "pairing_not_found" to WebLoginEnd.NOT_FOUND,
        )
        for ((error, end) in ends) {
            val status = if (error == "pairing_not_found") 404 else 409
            pairings.inspect = { throw refusal(status, error) }
            assertEquals(error, WebLoginStep.Ended(end), model().step)

            pairings.inspect = { pairing }
            pairings.approve = { throw refusal(status, error) }
            val deciding = model()
            deciding.approve()
            runCurrent()
            assertEquals(error, WebLoginStep.Ended(end), deciding.step)
        }
    }

    @Test
    fun `a failed A1 says why, and Try again asks again`() = runTest {
        val failures = listOf(
            refusal(429, "rate_limited") to WebLoginFailure.RATE_LIMITED,
            IOException("no route") to WebLoginFailure.NO_NETWORK,
            refusal(500, "internal_error") to WebLoginFailure.OTHER,
            refusal(422, "invalid_request") to WebLoginFailure.OTHER,
            WebPairingFormatException() to WebLoginFailure.OTHER,
        )
        for ((thrown, failure) in failures) {
            pairings.inspect = { throw thrown }
            val model = model()
            assertEquals("$thrown", WebLoginStep.Failed(failure), model.step)

            pairings.inspect = { pairing }
            model.retry()
            runCurrent()
            assertEquals(WebLoginStep.Asking(pairing, secondsLeft = 120), model.step)
        }
    }

    @Test
    fun `a decision that got no answer brings both buttons back, with why`() = runTest {
        pairings.approve = { throw IOException("dropped") }
        val model = model()
        model.approve()
        runCurrent()

        assertEquals(WebLoginStep.Asking(pairing, secondsLeft = 120, failure = WebLoginFailure.NO_NETWORK), model.step)

        pairings.approve = { pairing }
        model.approve()
        runCurrent()
        assertEquals(WebLoginStep.Approved, model.step)
        assertEquals(listOf("inspect", "approve", "approve"), pairings.calls)
    }

    @Test
    fun `a double tap sends one decision, and the other button sends none while it is out`() = runTest {
        val answer = CompletableDeferred<WebPairing>()
        pairings.approve = { answer.await() }
        val model = model()

        model.approve()
        model.approve()
        runCurrent()
        model.deny()
        model.approve()
        runCurrent()
        assertEquals(WebLoginStep.Asking(pairing, secondsLeft = 120, sending = WebLoginDecision.APPROVE), model.step)

        answer.complete(pairing)
        runCurrent()
        assertEquals(WebLoginStep.Approved, model.step)
        assertEquals(listOf("inspect", "approve"), pairings.calls)
    }

    @Test
    fun `the countdown runs to expires_in, then the page expires with no call`() = runTest {
        pairings.inspect = { pairing.copy(expiresIn = 5) }
        val model = model()
        assertEquals(5L, (model.step as WebLoginStep.Asking).secondsLeft)

        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(4L, (model.step as WebLoginStep.Asking).secondsLeft)

        advanceTimeBy(4_000)
        runCurrent()
        assertEquals(WebLoginStep.Ended(WebLoginEnd.EXPIRED), model.step)
        assertEquals(listOf("inspect"), pairings.calls)

        // Nothing left to approve.
        model.approve()
        runCurrent()
        assertEquals(listOf("inspect"), pairings.calls)
    }

    @Test
    fun `a decision out at zero is the backend's to judge`() = runTest {
        val answer = CompletableDeferred<WebPairing>()
        pairings.inspect = { pairing.copy(expiresIn = 2) }
        pairings.approve = { answer.await() }
        val model = model()
        model.approve()
        advanceTimeBy(3_000)
        runCurrent()
        assertEquals(WebLoginDecision.APPROVE, (model.step as WebLoginStep.Asking).sending)

        answer.complete(pairing)
        runCurrent()
        assertEquals(WebLoginStep.Approved, model.step)
    }

    @Test
    fun `not signed in, the page says so and sends nothing`() = runTest {
        assertEquals(WebLoginStep.NotSignedIn, model(access = WebLoginAccess.NotSignedIn).step)
        assertEquals(WebLoginStep.NotSignedIn, model(access = WebLoginAccess.NotSignedIn, opened = null).step)
        assertEquals(emptyList<String>(), pairings.calls)
    }

    @Test
    fun `a sign-in that ended or a session the backend refused is not signed in either`() = runTest {
        pairings.inspect = { throw NotSignedInException() }
        assertEquals(WebLoginStep.NotSignedIn, model().step)

        pairings.inspect = { pairing }
        pairings.approve = { throw refusal(401, "session_revoked") }
        val model = model()
        model.approve()
        runCurrent()
        assertEquals(WebLoginStep.NotSignedIn, model.step)
    }

    @Test
    fun `the demo cannot approve, and sends nothing`() = runTest {
        val model = model(access = WebLoginAccess.Demo)
        assertEquals(WebLoginStep.Demo, model.step)
        model.approve()
        runCurrent()
        assertEquals(emptyList<String>(), pairings.calls)
    }

    @Test
    fun `a link with no code is an invalid code, and sends nothing`() = runTest {
        assertEquals(WebLoginStep.Ended(WebLoginEnd.INVALID_CODE), model(opened = "https://share.tigerduck.app/WEBLOGIN").step)
        assertEquals(WebLoginStep.Ended(WebLoginEnd.INVALID_CODE), model(opened = "https://share.tigerduck.app/WEBLOGIN#").step)
        assertEquals(emptyList<String>(), pairings.calls)
    }

    @Test
    fun `the scanner takes a sign-in code, and says a class table code is none`() = runTest {
        val model = model(opened = null)
        assertEquals(WebLoginStep.Scanning, model.step)

        assertEquals(ScanAnswer.NOT_SHARE_CODE, model.scanned("https://example.com"))
        val classTable = "HTTPS://SHARE.TIGERDUCK.APP/CLASSTABLE/1ABCDEF"
        assertEquals(ScanAnswer.TAKEN, model.scanned(classTable))
        assertEquals(ScannerNotice.NOT_WEB_LOGIN, model.state.value.notice)
        // Still in view while the notice is up: held, and nothing else is taken meanwhile.
        assertEquals(ScanAnswer.HOLDING, model.scanned(classTable))
        assertEquals(ScanAnswer.BUSY, model.scanned(link))
        assertEquals(emptyList<String>(), pairings.calls)

        model.dismissNotice()
        assertEquals(ScanAnswer.TAKEN, model.scanned(link))
        runCurrent()
        assertEquals(WebLoginStep.Asking(pairing, secondsLeft = 120), model.step)
        assertEquals(listOf("inspect"), pairings.calls)
        assertEquals(ScanAnswer.BUSY, model.scanned(link))
    }

    @Test
    fun `the scanner says a sign-in link with no code is invalid`() = runTest {
        val model = model(opened = null)
        assertEquals(ScanAnswer.TAKEN, model.scanned("https://share.tigerduck.app/WEBLOGIN"))
        assertEquals(ScannerNotice.INVALID_CODE, model.state.value.notice)
        assertEquals(emptyList<String>(), pairings.calls)
    }

    @Test
    fun `an end reached from the scanner can scan again, and one from a link cannot`() = runTest {
        pairings.inspect = { throw refusal(404, "pairing_not_found") }
        val scanned = model(opened = null)
        scanned.scanned(link)
        runCurrent()
        assertEquals(WebLoginStep.Ended(WebLoginEnd.NOT_FOUND), scanned.step)
        scanned.scanAgain()
        assertEquals(WebLoginStep.Scanning, scanned.step)

        val linked = model()
        linked.scanAgain()
        assertEquals(WebLoginStep.Ended(WebLoginEnd.NOT_FOUND), linked.step)
    }

    @Test
    fun `a page closed with a call out shows nothing of its answer`() = runTest {
        val answer = CompletableDeferred<WebPairing>()
        pairings.approve = { answer.await() }
        val model = model()
        model.approve()
        runCurrent()
        model.close()
        answer.complete(pairing)
        runCurrent()
        assertEquals(WebLoginDecision.APPROVE, (model.step as WebLoginStep.Asking).sending)
    }

    @Test
    fun `the code is never logged, nor in the page's state, even from failures that carry it`() = runTest {
        ShadowLog.clear()
        // Each failure names the code, as a careless proxy or a wrapped exception could.
        pairings.inspect = { throw refusal(500, "internal_error", detail = code) }
        val model = model()
        pairings.inspect = { throw IllegalStateException("odd answer for $code") }
        model.retry()
        runCurrent()
        pairings.inspect = { pairing }
        pairings.approve = { throw IllegalStateException("approve of $code failed") }
        model.retry()
        runCurrent()
        model.approve()
        runCurrent()

        // The failures went through the line that logs, three times over, and no line names the code.
        assertEquals(3, ShadowLog.getLogs().count { it.tag == "WebLogin" })
        assertFalse(ShadowLog.getLogs().any { code in it.msg.orEmpty() || code in it.throwable?.toString().orEmpty() })
        assertFalse(code in model.state.value.toString())
    }
}
