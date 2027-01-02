package org.ntust.app.tigerduck.ui.screen.mail

import android.annotation.SuppressLint
import android.content.Context
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mail
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.component.EmptyStateView
import org.ntust.app.tigerduck.ui.component.newWebViewOrNull
import org.ntust.app.tigerduck.ui.theme.TigerDuckTheme
import org.ntust.app.tigerduck.util.PageZoom
import java.io.ByteArrayInputStream

/**
 * Spec §9.3. JavaScript, storage, file and content access are off; the network is blocked
 * until the user loads images, and even then only the mail's own `<img>` URLs pass
 * [WebViewClient.shouldInterceptRequest].
 *
 * Every `<a href>` in [document] was already rewritten by [MailHtmlDocument.rewriteLinks] to the
 * synthetic form `https://link.invalid/<n>`, `n` being that link's index into the `LinkedHtml.links`
 * returned with the document ([linkCount] is its size). [onLink] is called with `n` -- never a URL -- once
 * [WebViewClient.shouldOverrideUrlLoading] has confirmed the tapped URL is exactly that form
 * (via [parseLinkIndex]) and `n` is within [linkCount]; matching an index this way, rather than
 * a URL by any normalized comparison, means no WebView/Chromium canonicalization quirk can ever
 * cause a tap to be matched to the wrong link or no link at all. Anything else -- a URL that
 * isn't the synthetic form, an index outside `[0, linkCount)`, any other navigation attempt --
 * is ignored outright: no dialog, nothing opens, fail closed.
 *
 * [allowedRemoteUrls] must already be normalized with
 * [SchoolMailMessageViewModel.normalizedHref] -- Chromium hands [shouldInterceptRequest] its own
 * normalized [WebResourceRequest.getUrl] (lowercase host, "/" for an empty path, its own
 * percent-encoding), which a raw `<img src>` string from the sanitized HTML won't match
 * byte-for-byte even when it is the exact same URL, so the request URL is normalized the same
 * way before the membership check.
 */
@Composable
fun MailWebView(
    document: String,
    allowedRemoteUrls: Set<String>,
    linkCount: Int,
    backgroundColor: Int,
    onLink: (index: Int) -> Unit,
    modifier: Modifier = Modifier,
    /** The text size, in percent ([PageZoom]): the page reflows to it within its width, and its height follows. */
    textZoom: Int = PageZoom.DEFAULT,
    /** A tapped image outside any link, by the address the page has for it ([tappedImage]). */
    onImage: (source: String) -> Unit = {},
    /** Makes the WebView; a test hands in one that throws as a WebView that cannot load does. */
    createWebView: (Context) -> WebView = { WebView(it) },
    /** Whether the load failure with Retry shows in the mail's place; a caller that draws over the mail hands its own in. */
    unavailable: MutableState<Boolean> = rememberSaveable { mutableStateOf(false) },
) {
    val latestOnLink by rememberUpdatedState(onLink)
    val latestOnImage by rememberUpdatedState(onImage)
    val allowed by rememberUpdatedState(allowedRemoteUrls)
    val currentLinkCount by rememberUpdatedState(linkCount)
    // A WebView has no height until its page is first drawn, which left nothing at all under the
    // header while it loaded: longest the first time, which starts the WebView itself too. The
    // document last drawn, not a flag, so each later load (remote images let in, the mail's theme
    // changed) shows progress too.
    var drawnDocument by remember { mutableStateOf<Any?>(null) }
    // The system's WebView would not load (#834): the mail's load failure with Retry, which makes
    // a new one, rather than the crash a throwing factory would be. The same once the page's
    // renderer process is gone, which unhandled ends the app with it. Saved, so a list scrolled
    // away and back, or a screen made anew, does not load the mail that ended it again unasked.
    var isUnavailable by unavailable
    var attempt by remember { mutableIntStateOf(0) }
    if (isUnavailable) {
        EmptyStateView(
            icon = Icons.Filled.Mail,
            title = stringResource(R.string.school_mail_load_failed_title),
            message = null,
            modifier = modifier,
            actionLabel = stringResource(R.string.action_retry),
            onAction = {
                isUnavailable = false
                attempt++
            },
        )
        return
    }
    Box(modifier) {
        key(attempt) {
            AndroidView(
                modifier = Modifier.fillMaxWidth(),
                factory = { context ->
                    lockedDownWebView(context, backgroundColor, createWebView) { latestOnImage(it) }?.apply {
                        webViewClient = mailWebViewClient(
                            onDrawn = { drawnDocument = it },
                            linkCount = { currentLinkCount },
                            onLink = { latestOnLink(it) },
                            allowed = { allowed },
                            onGone = {
                                drawnDocument = null
                                isUnavailable = true
                            },
                        )
                    } ?: View(context).also { isUnavailable = true }
                },
                update = { view ->
                    if (view !is WebView) return@AndroidView
                    view.settings.blockNetworkLoads = allowed.isEmpty()
                    view.settings.textZoom = textZoom
                    view.setBackgroundColor(backgroundColor)
                    if (view.tag != document) {
                        view.tag = document
                        view.loadDataWithBaseURL(null, document, "text/html", "utf-8", null)
                    }
                },
                onRelease = { (it as? WebView)?.destroy() },
            )
        }
        if (drawnDocument != document) CircularProgressIndicator(Modifier.align(Alignment.Center).padding(24.dp))
    }
}

/**
 * The mail page's client: [onDrawn] with the document a page drew, the synthetic links to [onLink]
 * by index, no request through but the `data:` document and the [allowed] images ([MailWebView]),
 * and [onGone] once the renderer process is gone: the WebView is of no more use, and must leave the screen.
 */
private fun mailWebViewClient(
    onDrawn: (Any?) -> Unit,
    linkCount: () -> Int,
    onLink: (Int) -> Unit,
    allowed: () -> Set<String>,
    onGone: () -> Unit,
): WebViewClient = object : WebViewClient() {
    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        onGone()
        return true
    }

    override fun onPageCommitVisible(view: WebView, url: String?) {
        onDrawn(view.tag)
    }

    // Should the page never say it was drawn, it has at least loaded.
    override fun onPageFinished(view: WebView, url: String?) {
        onDrawn(view.tag)
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        parseLinkIndex(request.url.toString(), linkCount())?.let(onLink)
        return true
    }

    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        // MailWebView's loadDataWithBaseURL(null, document, ...) DOES reach here as a
        // main-frame `data:` request (Chromium's own
        // testLoadDataWithBaseUrlTriggersShouldInterceptRequest confirms this) --
        // the mail renders only because of the `data:` exemption right below, not
        // because the main frame is skipped. Removing that exemption would blank
        // every mail. A later main-frame navigation away from the loaded document
        // is stopped one layer up, by shouldOverrideUrlLoading, before it would
        // ever reach here as a followable request.
        if (request.url.scheme == "data") return null
        if (SchoolMailMessageViewModel.normalizedHref(request.url.toString()) in allowed()) return null
        return WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
    }
}

/**
 * A WebView with JavaScript, storage, file and content access off, as [MailWebView]'s doc says,
 * and no zoom of its own: the text size is [MailWebView]'s `textZoom`. A tap on an image goes to
 * [onImage] ([reportImageTaps]). Null when the system's WebView cannot load ([newWebViewOrNull]).
 */
private fun lockedDownWebView(
    context: Context,
    backgroundColor: Int,
    create: (Context) -> WebView,
    onImage: (String) -> Unit,
): WebView? = newWebViewOrNull(context, create)?.apply {
    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    setBackgroundColor(backgroundColor)
    isVerticalScrollBarEnabled = false
    isHorizontalScrollBarEnabled = false
    settings.apply {
        javaScriptEnabled = false
        javaScriptCanOpenWindowsAutomatically = false
        allowFileAccess = false
        allowContentAccess = false
        domStorageEnabled = false
        setGeolocationEnabled(false)
        setSupportMultipleWindows(false)
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        cacheMode = WebSettings.LOAD_NO_CACHE
        blockNetworkLoads = true
        safeBrowsingEnabled = true
        // No pinch or double-tap zoom, as on the iPhone (tigerduck-app#1047).
        setSupportZoom(false)
        builtInZoomControls = false
    }
    reportImageTaps(onImage)
}

/**
 * Hands [onImage] the image a single tap lands on. The WebView's own hit test names it, with
 * JavaScript off: it asks the page what is under a finger as it comes down, and has the answer by
 * the time the tap is confirmed as no double tap. The touches are only watched: the WebView still
 * has every one, a link's tap and the scroll among them.
 */
@SuppressLint("ClickableViewAccessibility")
private fun WebView.reportImageTaps(onImage: (String) -> Unit) {
    val taps = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            // Chromium's throws while it has no hit test to give: none come back yet, or destroyed.
            val hit = runCatching { hitTestResult }.getOrNull() ?: return false
            tappedImage(hit.type, hit.extra)?.let(onImage)
            return false
        }
    })
    setOnTouchListener { _, event ->
        taps.onTouchEvent(event)
        false
    }
}

/**
 * The address of the image a tap hit, as the page has it: a `data:` address or a web one. Not
 * an image inside a link ([WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE]), whose tap stays the
 * link's, with its check.
 */
internal fun tappedImage(type: Int, extra: String?): String? =
    extra?.takeIf { type == WebView.HitTestResult.IMAGE_TYPE && it.isNotBlank() }

// Exactly what MailHtmlDocument.rewriteLinks emits: https://link.invalid/<decimal index>, no
// leading zeros, no userinfo/port/query/fragment, nothing else. Anything that doesn't match this
// precisely -- a real href that somehow wasn't rewritten, a redirect, a typo'd scheme -- fails
// closed rather than being treated as some link.
private val LINK_URL = Regex("""^https://link\.invalid/(0|[1-9][0-9]*)$""")

/** See [MailWebView]'s doc. Returns the link index only for the exact synthetic form, in range. */
internal fun parseLinkIndex(url: String, linkCount: Int): Int? {
    val index = LINK_URL.matchEntire(url)?.groupValues?.get(1)?.toIntOrNull() ?: return null
    return index.takeIf { it in 0 until linkCount }
}

/**
 * The app's own colors for a mail's page. By [TigerDuckTheme.isDarkMode], the theme the app is drawn
 * in, and not isSystemInDarkTheme(): that is the system's setting alone, which the app's own may
 * disagree with. Remembered: building it finds the link color that reads on the surface, a search not
 * worth repeating on every recomposition.
 */
@Composable
internal fun rememberMailTheme(): MailHtmlTheme {
    val cs = MaterialTheme.colorScheme
    val isDark = TigerDuckTheme.isDarkMode
    return remember(cs.surface, cs.onSurface, isDark) {
        MailHtmlTheme(background = cs.surface.toCssHex(), foreground = cs.onSurface.toCssHex(), isDark = isDark)
    }
}
