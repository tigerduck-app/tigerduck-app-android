package org.ntust.app.tigerduck.ui.screen.browser

import android.net.Uri
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.ntust.app.tigerduck.util.PageZoom
import org.ntust.app.tigerduck.browser.BrowserColors
import org.ntust.app.tigerduck.browser.CertificateInfo
import org.ntust.app.tigerduck.browser.CertificateRefusal
import org.ntust.app.tigerduck.browser.FindMode
import org.ntust.app.tigerduck.browser.UploadSource

/** What the TigerDuck browser shows over or in place of the page. */
@Stable
class BrowserPageState {
    /** The page on screen now, not the link opened, which a redirect leaves behind. */
    var url by mutableStateOf<String?>(null)
    var title by mutableStateOf<String?>(null)

    /** 0 to 100 while loading. */
    var progress by mutableIntStateOf(0)
    var loading by mutableStateOf(false)
    var canGoBack by mutableStateOf(false)
    var canGoForward by mutableStateOf(false)

    /** The main frame's certificate, once a page has loaded over https. */
    var certificate by mutableStateOf<CertificateInfo?>(null)

    /** Whether the page is dark, as last read from it; null until known. */
    var pageDark by mutableStateOf<Boolean?>(null)

    /** Whether the WebView itself darkens the page, as last read from it: find's highlights follow. */
    var darkened by mutableStateOf(false)

    var error by mutableStateOf<BrowserError?>(null)
    var find by mutableStateOf<FindState?>(null)

    /** A link off the allowlist the page asked to open, waiting on the student's answer. */
    var outsideUrl by mutableStateOf<String?>(null)

    /** A link long-pressed, for its menu. */
    var linkMenuUrl by mutableStateOf<String?>(null)

    var dialog by mutableStateOf<PageDialog?>(null)
    var upload by mutableStateOf<UploadRequest?>(null)
    var signIn by mutableStateOf<SignInState?>(null)

    /** Whether the page's site has signed the browser in, for the address sheet. */
    var signedIn by mutableStateOf(false)

    /**
     * Whether the page scrolled the bars away ([BrowserChromeCollapse]); the screen still shows them
     * while something over the page needs them, and for TalkBack.
     */
    var barsCollapsed by mutableStateOf(false)

    var zoom by mutableIntStateOf(PageZoom.DEFAULT)
    var desktopSite by mutableStateOf(false)

    /**
     * Opened at the student's risk ([InAppBrowser.openAtRisk]): no page here is called secure, nothing
     * signs in, and the zoom and desktop site stay as they start.
     */
    var atRisk by mutableStateOf(false)

    /**
     * Reads how dark the page is ([pageDark]), and whether the WebView darkens it ([darkened]), from
     * [result], what [BrowserColors.TONE_PROBE] gave back, as the page was told ([toldDark]), where
     * the WebView [darkens] pages.
     */
    fun readTone(result: String?, toldDark: Boolean, darkens: Boolean) {
        runCatching { BrowserColors.pageTone(result, toldDark, darkened = darkens) }.getOrNull()?.let { pageDark = it }
        darkened = runCatching { BrowserColors.darkensPage(result, toldDark, darkens) }.getOrDefault(false)
    }

    val host: String? get() = url?.toHttpUrlOrNull()?.host
    val isHttps: Boolean get() = url?.toHttpUrlOrNull()?.isHttps == true

    /**
     * Whether find and print have a page to work on: one is on screen, and neither an error page
     * nor the sign-in screen stands in its place. A sign-in names the page on its way before it
     * loads, with its screen up.
     */
    val canUsePage: Boolean get() = url != null && error == null && signIn == null

    /** Whether the page's certificate was refused: then nothing calls its connection secure. */
    val certificateRefused: Boolean get() = error is BrowserError.BadCertificate

    /** How far the page's connection can be trusted; every lock the browser draws says this. */
    val connection: PageConnection
        get() = when {
            certificateRefused || atRisk -> PageConnection.UNTRUSTED
            isHttps -> PageConnection.SECURE
            else -> PageConnection.PLAIN
        }

    /** The refused page the student may open at their own risk, under the certificate notice. */
    val riskRefusal: CertificateRefusal? get() = (error as? BrowserError.BadCertificate)?.refusal

    /** The certificate View certificate shows: the refused one while it is refused, never the page's before. */
    val shownCertificate: CertificateInfo?
        get() = when (val refused = error) {
            is BrowserError.BadCertificate -> refused.certificate
            else -> certificate
        }
}

/** A page's connection, as the browser calls it. */
enum class PageConnection {
    /** Encrypted, to a certificate the phone accepts. */
    SECURE,
    /** Not encrypted. */
    PLAIN,
    /** To a certificate that was refused, now or before the student opened the page at their own risk. */
    UNTRUSTED,
}

sealed interface BrowserError {
    val host: String?

    /** The page did not load: no network, a server not answering. */
    data class Unreachable(override val host: String?) : BrowserError

    /**
     * The page's [certificate] failed, when the WebView gave it; the page is never shown here. With a
     * [refusal] where it may open at the student's risk, in a browser of its own.
     */
    data class BadCertificate(
        override val host: String?,
        val certificate: CertificateInfo? = null,
        val refusal: CertificateRefusal? = null,
    ) : BrowserError
}

/**
 * Find in page: what is looked for and how ([mode]), which match is on screen (from 1) and how
 * many there are, once the search is [done].
 */
data class FindState(
    val query: String = "",
    val ordinal: Int = 0,
    val count: Int = 0,
    val done: Boolean = true,
    val mode: FindMode = FindMode.PLAIN,
)

/**
 * A page's `alert`, `confirm` or `prompt`, answered once through [answer]; or a file it started to
 * [Kind.DOWNLOAD], whose [message] is the file's name and [host] the one it comes from, saved if confirmed.
 */
data class PageDialog(
    val kind: Kind,
    val host: String?,
    val message: String,
    val defaultValue: String? = null,
    val answer: (confirmed: Boolean, value: String?) -> Unit,
) {
    enum class Kind { ALERT, CONFIRM, PROMPT, DOWNLOAD }
}

/** A page's file field asking for a file, answered once through [deliver]. */
data class UploadRequest(
    val host: String?,
    val sources: List<UploadSource>,
    val imagesOnly: Boolean,
    val acceptTypes: List<String>,
    val multiple: Boolean,
    val deliver: (Array<Uri>?) -> Unit,
)

/**
 * The browser's own sign-in screen, in place of a site's sign-in page: [working] while a try is
 * on its way, and otherwise the automatic sign-in failed, for Retry.
 */
data class SignInState(
    val siteName: String,
    val target: String,
    val working: Boolean = false,
)
