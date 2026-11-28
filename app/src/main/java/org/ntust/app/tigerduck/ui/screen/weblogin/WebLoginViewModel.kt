package org.ntust.app.tigerduck.ui.screen.weblogin

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import org.ntust.app.tigerduck.BuildConfig
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.demo.DemoLimits
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.weblogin.WebLoginLink
import org.ntust.app.tigerduck.weblogin.WebLoginRequest
import org.ntust.app.tigerduck.weblogin.WebLoginRequests
import org.ntust.app.tigerduck.weblogin.WebPairings
import javax.inject.Inject

/**
 * The app's one TigerDuck Web sign-in page, held at the activity, above the pages, as the class
 * table import is: a link, the class table's scanner and Settings can each open it from anywhere.
 * It takes each request [WebLoginRequests] holds while its activity is on screen ([takeRequests]),
 * in place of the page open before unless a pairing is on that one.
 */
@HiltViewModel
class WebLoginViewModel @Inject constructor(
    private val client: WebPairings,
    private val requests: WebLoginRequests,
    private val sessions: AccountSessions,
    private val authService: AuthService,
) : ViewModel() {
    private val _session = MutableStateFlow<WebLoginModel?>(null)

    /** The sign-in on screen, null while none is. */
    val session: StateFlow<WebLoginModel?> = _session.asStateFlow()

    // Each page's calls and countdown, ended with it.
    private var pageScope: CoroutineScope? = null

    // The request the page on screen was opened with, and one that came while a pairing was on
    // screen, which opens once that page is closed.
    private var shownRequest: WebLoginRequest? = null
    private var waiting: WebLoginRequest? = null

    /**
     * Takes each request [WebLoginRequests] holds, for as long as the caller runs it. The host runs
     * it only while its activity is on screen: one stopped behind another app's, as the app's own
     * is when a link starts a second one in that app's task, would open the page where no one sees
     * it, and the request would be gone.
     */
    suspend fun takeRequests() {
        requests.pending.collect { if (it != null) requests.take()?.let(::open) }
    }

    /** Settings' row: the scanner. */
    fun scan() = requests.scan()

    /**
     * Shows [request], unless a pairing is on screen: then it waits, the page says so, and it opens
     * once the student closes that page. A decision always goes to the number it was made on. The
     * newest request wins: one that waited is dropped once a newer one is shown or waits instead.
     * The page's own request again, as a link tapped twice, is that page: it opens nothing more.
     */
    private fun open(request: WebLoginRequest) {
        val shown = _session.value
        if (shown != null && request == shownRequest) return
        if (shown != null && shown.holdsPairing) {
            waiting = request
            shown.newerRequestWaiting()
            return
        }
        waiting = null
        show(request)
    }

    private fun show(request: WebLoginRequest) {
        dismiss()
        shownRequest = request
        val scope = CoroutineScope(viewModelScope.coroutineContext + SupervisorJob(viewModelScope.coroutineContext.job))
        pageScope = scope
        _session.value = when (request) {
            is WebLoginRequest.Link -> WebLoginModel(client, access(), scope, request.link, SystemClock::elapsedRealtime)
            WebLoginRequest.Scan -> WebLoginModel(client, access(), scope, link = null, SystemClock::elapsedRealtime)
            // Never in a release build, whatever asked: its answers are made up.
            is WebLoginRequest.Preview -> if (BuildConfig.DEBUG) preview(request, scope) else null
        }
    }

    /**
     * Who the page approves for, read once as it opens: no one while the school account is signed
     * out, as TigerSync's session is that account's, and never the demo, which counts as signed in.
     */
    @OptIn(StartsAccountWork::class)
    private fun access(): WebLoginAccess {
        val signIn = sessions.school.current
        return when {
            !authService.authState.value || !signIn.isCurrent -> WebLoginAccess.NotSignedIn
            !DemoLimits.approvesWebSignIns(signIn) -> WebLoginAccess.Demo
            else -> WebLoginAccess.SignedIn(signIn)
        }
    }

    // A sign-in of no account, which the made-up client never sends.
    private fun preview(request: WebLoginRequest.Preview, scope: CoroutineScope) = WebLoginModel(
        WebLoginPreview(request.sample), WebLoginAccess.SignedIn(SignInSeries().current), scope,
        WebLoginLink.read(WebLoginPreview.LINK), SystemClock::elapsedRealtime,
    )

    /** The student closed the page: a request that waited for it opens now. */
    fun end() {
        dismiss()
        waiting?.let {
            waiting = null
            show(it)
        }
    }

    private fun dismiss() {
        shownRequest = null
        _session.value?.close()
        _session.value = null
        pageScope?.cancel()
        pageScope = null
    }

    override fun onCleared() {
        waiting = null
        dismiss()
    }
}
