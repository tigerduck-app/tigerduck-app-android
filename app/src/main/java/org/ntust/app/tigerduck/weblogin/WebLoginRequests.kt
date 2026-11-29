package org.ntust.app.tigerduck.weblogin

import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import javax.inject.Inject
import javax.inject.Singleton

/** Why the TigerDuck Web sign-in page opens. */
sealed interface WebLoginRequest {
    /** A sign-in link: opened from the system camera or another app, or read by the class table's scanner. */
    data class Link(val link: WebLoginLink) : WebLoginRequest

    /** Settings › TigerSync's row: the scanner, for the browser's QR code. */
    data object Scan : WebLoginRequest

    /** Settings › Developer, in a debug build only: the page over a made-up answer, which sends nothing. */
    data class Preview(val sample: WebLoginSample) : WebLoginRequest
}

/** The made-up pairings Settings › Developer opens the page with. */
enum class WebLoginSample { TAIWAN, EAST_ASIA, ABROAD, NO_PLACE, EXPIRING }

/**
 * Where every way into the sign-in page hands its request: the links MainActivity takes, the class
 * table's scanner, and Settings. The page's view model takes each in turn, once it is there: a link
 * can come before the app's pages are, at its start or during onboarding. In memory only, so the
 * code it may hold is never written anywhere. A newer request replaces one not yet taken.
 */
@Singleton
class WebLoginRequests @Inject constructor() {
    private val _pending = MutableStateFlow<WebLoginRequest?>(null)

    /** The request not yet taken, if any. */
    val pending: StateFlow<WebLoginRequest?> = _pending.asStateFlow()

    fun open(link: WebLoginLink) {
        _pending.value = WebLoginRequest.Link(link)
    }

    fun scan() {
        _pending.value = WebLoginRequest.Scan
    }

    fun preview(sample: WebLoginSample) {
        _pending.value = WebLoginRequest.Preview(sample)
    }

    /** The pending request, which is then gone. */
    fun take(): WebLoginRequest? = _pending.getAndUpdate { null }
}

/** How a composable Hilt does not inject reaches [WebLoginRequests]. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface WebLoginEntryPoint {
    fun webLoginRequests(): WebLoginRequests
}
