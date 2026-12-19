package org.ntust.app.tigerduck.ui.screen.browser

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.ntust.app.tigerduck.browser.BrowserSignIns
import org.ntust.app.tigerduck.browser.CertificateInfo
import org.ntust.app.tigerduck.browser.CertificateRefusal

/**
 * What the browser keeps about its main-frame loads: the page Retry and "Open in browser" name
 * ([loadingUrl]), the error shown over the page, and the page a sign-in goes on to
 * ([signInTarget]). Apart from the activity so a test can run it.
 *
 * The WebView reports a page's loads whether or not the browser was asked about them: a form's
 * POST and a move through the history only start. A failed load's error comes before the start of
 * its error page on some WebViews and after it on others, so an error stays up through the start
 * of the page it is for, and any other start takes it down.
 */
internal class BrowserLoads(private val state: BrowserPageState, private val signIns: BrowserSignIns) {
    /** The page loaded, or loading, last, by its [address]. */
    val loadingUrl: String? get() = current?.let(::address)

    /** The page loaded, or loading, last, as the WebView names it. */
    private var current: String? = null

    /**
     * The page a sign-in under way goes on to; null once a page of its site shows, and once another
     * navigation starts or its own turns into a download (see [SignInReturnPage.signInTarget]).
     */
    var signInTarget: String?
        get() = returnPage.signInTarget
        set(value) {
            returnPage.signInTarget = value
        }

    private var startedUrl: String? = null

    /** The main-frame request out last, till a page starts or a navigation supersedes it; written off the main thread. */
    @Volatile
    private var mainFrameRequest: String? = null

    /** A page whose error came before the page started. */
    private var failedBeforeStart: String? = null

    /** The pages a sign-in goes back to: the navigation's, through its redirects to a sign-in page, and the sign-in's own. */
    private val returnPage = SignInReturnPage(
        isReturnPage = { url -> signIns.forUrl(url)?.isReturnPage(url) == true },
        isSignInLink = { url -> signIns.forUrl(url)?.isSignInLink(url) == true },
    )

    /**
     * A main-frame navigation to [url] the browser is asked about, whether it lets it go or not: a
     * server's [redirect] of the one under way, or else a new one, a tap, a page's script or the
     * browser's own load.
     */
    fun navigating(url: String, redirect: Boolean) = if (redirect) returnPage.redirected(url) else returnPage.started(url)

    /** A load the app chose, or a page's navigation the browser let through. */
    fun requested(url: String) {
        current = url
        // A navigation of its own, or the redirect a request went to: the request is no longer the page's.
        mainFrameRequest = null
        failedBeforeStart = null
    }

    /**
     * A main-frame request for [url] goes out (shouldInterceptRequest, off the main thread): a
     * form's POST included, which nothing else reports before its page starts.
     */
    fun mainFrameRequested(url: String) {
        returnPage.requested(url)
        mainFrameRequest = url
    }

    /** [url]'s page started: the WebView says so as the page commits. */
    fun started(url: String) {
        returnPage.committed()
        current = url
        // The page it was for has started, or another has instead.
        mainFrameRequest = null
        if (failedBeforeStart != url) state.error = null
        failedBeforeStart = null
        startedUrl = url
        // A page of the site, past its sign-in links: whatever needs a sign-in next asks from the page it is on.
        if (signIns.forUrl(url)?.isReturnPage(url) == true) signInTarget = null
    }

    /** [url]'s page finished, failed or not. */
    fun finished(url: String) {
        if (url == startedUrl) startedUrl = null
    }

    /**
     * The WebView refused [url]'s certificate; true when that was the page's own, which then shows
     * the certificate error, with [refusal] when it may open at risk. The WebView asks about an image
     * or a script on the page too: refused all the same, it leaves the page as it is.
     */
    fun certificateFailed(url: String?, host: String?, certificate: CertificateInfo? = null, refusal: CertificateRefusal? = null): Boolean {
        if (url == null || (url != current && url != state.url && url != mainFrameRequest)) return false
        failed(url, BrowserError.BadCertificate(host, certificate, refusal?.takeIf { it.url == url }))
        return true
    }

    /**
     * The address [url] goes by in the bars, the address sheet, Retry and "Open in browser": a
     * site's sign-in link stands for the page it signs in to, or the site itself.
     */
    fun address(url: String): String {
        if (signIns.forUrl(url)?.isSignInLink(url) != true) return url
        return signInTarget ?: url.toHttpUrlOrNull()?.resolve("/")?.toString() ?: url
    }

    /** The main-frame load of [url] failed with [error]. */
    fun failed(url: String?, error: BrowserError) {
        state.error = error
        if (url == null) return
        returnPage.failed(url)
        current = url
        failedBeforeStart = if (url == startedUrl) null else url
    }

    /**
     * The main-frame navigation to [url] turned into a download: the page shown stays, the file's
     * address is no page to load again or to go back to, and a sign-in it was for is done.
     */
    fun downloaded(url: String) {
        returnPage.downloaded(url)
        if (url == current) current = null
    }

    /**
     * The page the site's sign-in page at [url] came in the way of, for the sign-in to go on to:
     * the one a sign-in under way is for, or else the one the navigation asked for ([returnPage]),
     * or the page being loaded or shown, where the site can go back to it. Never one of the site's
     * sign-in links, which work once.
     */
    fun signInReturn(url: String): String {
        val provider = signIns.forUrl(url)
        val returnable = { page: String? -> page?.takeIf { provider?.isReturnPage(it) == true } }
        return signInTarget ?: returnable(returnPage.page) ?: returnable(current) ?: returnable(state.url) ?: url
    }
}
