package org.ntust.app.tigerduck.ui.screen.weblogin

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.auth.NotSignedInException
import org.ntust.app.tigerduck.network.backend.backendError
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableImportModel.ScanAnswer
import org.ntust.app.tigerduck.util.logSummary
import org.ntust.app.tigerduck.weblogin.WebLoginCode
import org.ntust.app.tigerduck.weblogin.WebLoginLink
import org.ntust.app.tigerduck.weblogin.WebPairing
import org.ntust.app.tigerduck.weblogin.WebPairings
import java.io.IOException
import java.time.Instant

/** Whom the page may approve for, read once as it opens. */
sealed interface WebLoginAccess {
    /** Signed in: every call goes under [signIn], and none once it has ended. */
    data class SignedIn(val signIn: SignIn) : WebLoginAccess

    data object NotSignedIn : WebLoginAccess

    data object Demo : WebLoginAccess
}

/** The pairing's own end, which no call can change: each the backend's code, or the link's. */
enum class WebLoginEnd { EXPIRED, USED, CANCELLED, DENIED, NOT_FOUND, INVALID_CODE }

/** A call that did not get an answer it can act on; Try again sends it again. */
enum class WebLoginFailure { RATE_LIMITED, NO_NETWORK, OTHER }

enum class WebLoginDecision { APPROVE, DENY }

/** Over the scanner: a code it read that it cannot take. */
enum class ScannerNotice { NOT_WEB_LOGIN, INVALID_CODE }

/** Where the page is. One call at a time: none starts while [Loading] or a [Asking.sending] is out. */
sealed interface WebLoginStep {
    data object Scanning : WebLoginStep

    /** A1 is out. */
    data object Loading : WebLoginStep

    /**
     * The pairing, for the student to approve or deny. [secondsLeft] counts down to its end, null
     * when the backend gave none; [sending] is the decision out, and [failure] why the last one
     * got no answer, with both buttons back.
     */
    data class Asking(
        val pairing: WebPairing,
        val secondsLeft: Long?,
        val sending: WebLoginDecision? = null,
        val failure: WebLoginFailure? = null,
    ) : WebLoginStep

    data object Approved : WebLoginStep

    data object Denied : WebLoginStep

    data class Ended(val end: WebLoginEnd) : WebLoginStep

    /** A1 got no answer; Try again asks again. */
    data class Failed(val failure: WebLoginFailure) : WebLoginStep

    data object NotSignedIn : WebLoginStep

    data object Demo : WebLoginStep
}

data class WebLoginState(
    val step: WebLoginStep,
    /** Opened by Settings' scanner, which a dead end can go back to. */
    val fromScanner: Boolean,
    val notice: ScannerNotice? = null,
    /** Another sign-in request came while this one was shown; it opens once this page is closed. */
    val newerWaiting: Boolean = false,
)

/**
 * One TigerDuck Web sign-in on this phone: the scanner, A1's answer for the student to read, and
 * their decision, sent once (`docs/web-sessions.md`, "Pairing"). [link] is the one a link or the
 * class table's scanner opened it with; null starts with the scanner. Nothing is sent without a
 * sign-in of [access]'s, and nothing at all for the demo. [elapsedMs] is a clock that never jumps,
 * which the countdown runs on, and [now] the wall clock, for an answer that gives no seconds left.
 */
class WebLoginModel(
    private val pairings: WebPairings,
    private val access: WebLoginAccess,
    private val scope: CoroutineScope,
    link: WebLoginLink?,
    private val elapsedMs: () -> Long,
    private val now: () -> Instant = Instant::now,
) {
    private val _state = MutableStateFlow(WebLoginState(step = WebLoginStep.Loading, fromScanner = link == null))
    val state: StateFlow<WebLoginState> = _state.asStateFlow()

    private var code: WebLoginCode? = null
    private var call: Job? = null
    private var ticker: Job? = null

    // When the pairing ends, on [elapsedMs]'s clock; null for one with no end given.
    private var deadlineMs: Long? = null

    // The code the notice over the scanner is for, which the camera holds while it stays in view.
    private var noticeText: String? = null

    init {
        val step = when (access) {
            WebLoginAccess.NotSignedIn -> WebLoginStep.NotSignedIn
            WebLoginAccess.Demo -> WebLoginStep.Demo
            is WebLoginAccess.SignedIn -> null
        }
        when {
            step != null -> setStep(step)
            link == null -> setStep(WebLoginStep.Scanning)
            else -> open(link)
        }
    }

    private fun open(link: WebLoginLink) {
        when (link) {
            WebLoginLink.Invalid -> setStep(WebLoginStep.Ended(WebLoginEnd.INVALID_CODE))
            is WebLoginLink.Code -> {
                code = link.code
                inspect()
            }
        }
    }

    /**
     * A QR code the scanner read: a sign-in link is taken, another share link or a sign-in link
     * without a code gets a notice, and anything else is passed over, so scanning goes on.
     */
    fun scanned(text: String): ScanAnswer {
        val state = _state.value
        if (state.step != WebLoginStep.Scanning || state.notice != null) {
            return if (text == noticeText) ScanAnswer.HOLDING else ScanAnswer.BUSY
        }
        val notice = when (val link = WebLoginLink.read(text)) {
            is WebLoginLink.Code -> {
                open(link)
                return ScanAnswer.TAKEN
            }
            WebLoginLink.Invalid -> ScannerNotice.INVALID_CODE
            null -> if (WebLoginLink.isShareLink(text)) ScannerNotice.NOT_WEB_LOGIN else return ScanAnswer.NOT_SHARE_CODE
        }
        noticeText = text
        _state.update { it.copy(notice = notice) }
        return ScanAnswer.TAKEN
    }

    fun dismissNotice() {
        _state.update { it.copy(notice = null) }
    }

    /** Back to the scanner from an end, for a page Settings' scanner opened. */
    fun scanAgain() {
        if (!_state.value.fromScanner || isBusy()) return
        stopTicker()
        code = null
        noticeText = null
        setStep(WebLoginStep.Scanning)
    }

    fun approve() = decide(WebLoginDecision.APPROVE)

    fun deny() = decide(WebLoginDecision.DENY)

    /**
     * Whether a pairing is on its way to the page or on it: A1 is out, or the number is shown. A
     * newer request must not take the page's place then, or a tap meant for this number would go
     * to another's.
     */
    val holdsPairing: Boolean
        get() = _state.value.step.let { it == WebLoginStep.Loading || it is WebLoginStep.Asking }

    /** Another request came, and waits for this page to close. */
    fun newerRequestWaiting() {
        _state.update { it.copy(newerWaiting = true) }
    }

    /** A1 again, after it got no answer. */
    fun retry() {
        if (_state.value.step is WebLoginStep.Failed) inspect()
    }

    /** The page closed: nothing more is sent, and an answer still on its way changes nothing. */
    fun close() {
        call?.cancel()
        stopTicker()
    }

    private fun isBusy(): Boolean {
        val step = _state.value.step
        return step == WebLoginStep.Loading || (step is WebLoginStep.Asking && step.sending != null)
    }

    private fun inspect() {
        val signIn = (access as? WebLoginAccess.SignedIn)?.signIn ?: return
        val code = code ?: return
        setStep(WebLoginStep.Loading)
        call = scope.launch {
            val asked = elapsedMs()
            val pairing = try {
                pairings.inspect(code, signIn)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                setStep(stepFor(e) ?: WebLoginStep.Failed(failureOf(e)))
                return@launch
            }
            startCountdown(pairing, asked)
        }
    }

    private fun decide(decision: WebLoginDecision) {
        val signIn = (access as? WebLoginAccess.SignedIn)?.signIn ?: return
        val code = code ?: return
        val asking = _state.value.step as? WebLoginStep.Asking ?: return
        if (asking.sending != null) return
        setStep(asking.copy(sending = decision, failure = null))
        call = scope.launch {
            try {
                when (decision) {
                    WebLoginDecision.APPROVE -> pairings.approve(code, signIn)
                    WebLoginDecision.DENY -> pairings.deny(code, signIn)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val step = stepFor(e)
                if (step != null) {
                    stopTicker()
                    setStep(step)
                } else {
                    // The buttons come back, with why; the countdown may have run out meanwhile.
                    _state.update { state ->
                        val current = state.step as? WebLoginStep.Asking ?: return@update state
                        state.copy(step = current.copy(sending = null, failure = failureOf(e)))
                    }
                    expireIfDue()
                }
                return@launch
            }
            stopTicker()
            setStep(if (decision == WebLoginDecision.APPROVE) WebLoginStep.Approved else WebLoginStep.Denied)
        }
    }

    /**
     * The pairing's countdown, from the seconds it had left when A1 was sent, [askedAt]: sooner
     * rather than later, and on a clock that never jumps, so no phone clock is compared with the
     * server's. Without them it counts to `expires_at` by the wall clock.
     */
    private fun startCountdown(pairing: WebPairing, askedAt: Long) {
        deadlineMs = pairing.expiresIn?.let { askedAt + it * 1_000 }
            ?: pairing.expiresAt?.let { elapsedMs() + (it.toEpochMilli() - now().toEpochMilli()) }
        setStep(WebLoginStep.Asking(pairing, secondsLeft()))
        if (expireIfDue()) return
        stopTicker()
        ticker = scope.launch {
            while (true) {
                val deadline = deadlineMs ?: return@launch
                // To the next whole second left, so the count changes as it passes.
                delay(((deadline - elapsedMs()).mod(1_000L)).let { if (it == 0L) 1_000L else it })
                _state.update { state ->
                    val asking = state.step as? WebLoginStep.Asking ?: return@launch
                    state.copy(step = asking.copy(secondsLeft = secondsLeft()))
                }
                if (expireIfDue()) return@launch
            }
        }
    }

    private fun secondsLeft(): Long? = deadlineMs?.let { ((it - elapsedMs()).coerceAtLeast(0) + 999) / 1_000 }

    /**
     * At zero the pairing is over, which the page shows with no call. Not while a decision is out:
     * the backend decides whether it came in time, and the page shows its answer.
     */
    private fun expireIfDue(): Boolean {
        val asking = _state.value.step as? WebLoginStep.Asking ?: return false
        if (asking.sending != null || secondsLeft() != 0L) return false
        stopTicker()
        setStep(WebLoginStep.Ended(WebLoginEnd.EXPIRED))
        return true
    }

    private fun stopTicker() {
        ticker?.cancel()
        ticker = null
    }

    private fun setStep(step: WebLoginStep) {
        _state.update { it.copy(step = step, notice = if (step == WebLoginStep.Scanning) it.notice else null) }
    }

    /** The step a refusal leads to: the pairing's end, or the session's; null for one Try again may get past. */
    private fun stepFor(e: Exception): WebLoginStep? {
        if (e is NotSignedInException) return WebLoginStep.NotSignedIn
        val error = e.backendError() ?: return null
        val end = when (error.code) {
            "pairing_expired" -> WebLoginEnd.EXPIRED
            "pairing_used" -> WebLoginEnd.USED
            "pairing_cancelled" -> WebLoginEnd.CANCELLED
            "pairing_denied" -> WebLoginEnd.DENIED
            "pairing_not_found" -> WebLoginEnd.NOT_FOUND
            else -> null
        }
        return when {
            end != null -> WebLoginStep.Ended(end)
            // The backend refused the session itself: it takes a sign-in again.
            error.refusesSession -> WebLoginStep.NotSignedIn
            else -> null
        }
    }

    private fun failureOf(e: Exception): WebLoginFailure {
        val error = e.backendError()
        return when {
            error?.status == HTTP_TOO_MANY_REQUESTS -> WebLoginFailure.RATE_LIMITED
            error == null && e is IOException -> WebLoginFailure.NO_NETWORK
            else -> {
                Log.w(TAG, "A web sign-in call failed: ${e.logSummary()}")
                WebLoginFailure.OTHER
            }
        }
    }

    private companion object {
        const val TAG = "WebLogin"
        const val HTTP_TOO_MANY_REQUESTS = 429
    }
}
