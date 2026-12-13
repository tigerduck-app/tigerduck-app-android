package org.ntust.app.tigerduck.ui.screen.debug

import android.annotation.SuppressLint
import android.content.Context
import android.net.http.SslError
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.ntust.app.tigerduck.network.moodle.MoodleLaunchToken
import org.ntust.app.tigerduck.network.moodle.MoodleSite
import org.ntust.app.tigerduck.shared.tls.UnverifiedOrigin

/**
 * A local Moodle's `launch.php` for the Moodle app, in a page of its own over the Moodle backend
 * screen, where the developer signs in on Moodle's own form. The Moodle app's link Moodle answers
 * with, `moodlemobile://token=…`, is caught and read ([MoodleLaunchToken.read]): it never loads, and
 * never leaves the app for another.
 *
 * The app keeps the page itself on the site: what loads at the top is https on the very origin
 * entered, and nothing else ([signInPageGoes]). `shouldOverrideUrlLoading` refuses any other
 * top-level navigation, a GET's redirect included, and `shouldInterceptRequest` answers any other
 * top-level request, a form's POST included, with a refusal of its own. The password itself goes
 * wherever the developer's own Moodle's sign-in page sends it: its scripts, its frames (any https
 * page), and a POST's 307 or 308 redirect, which reaches no WebView callback, are beyond the app's
 * checks. It is the developer's own Moodle and password. The page's images, scripts and styles
 * load as the page asks.
 *
 * The site's certificate is not verified, at the origin entered ([MoodleSite.mayProceedPast]), so a
 * new site on an IP address can be signed in to before it is saved; never where a pin set in force
 * covers the host. WebView remembers going past a certificate by host, not by port, so the same
 * certificate on another port of that host passes there too; any other certificate error is
 * canceled, as WebView does by itself.
 *
 * The site's cookies go before and after: Moodle hands out the private token only right after a
 * sign-in, and the seed user's session is not left for the TigerDuck browser, which shares this
 * WebView's cookies.
 */
@Composable
internal fun MoodleSignInPage(origin: HttpUrl, pinned: (host: String) -> Boolean, onDone: (MoodleLaunchToken.Launch) -> Unit, onCancel: () -> Unit) {
    val passport = remember { MoodleLaunchToken.newPassport() }
    val site = remember(origin) { MoodleSite.originOf(origin) }
    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize()) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                    Text("Sign in to $site", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).padding(start = 8.dp))
                    TextButton(onClick = onCancel) { Text("Cancel") }
                }
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { context ->
                        forgetCookies(site)
                        val unverified = UnverifiedOrigin(origin.host, origin.port)
                        signInWebView(context, site, passport, unverified, pinned, onDone).apply { loadUrl(MoodleLaunchToken.launchUrl(origin, passport)) }
                    },
                    onRelease = { web ->
                        web.stopLoading()
                        web.destroy()
                        forgetCookies(site)
                    },
                )
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun signInWebView(
    context: Context,
    site: String,
    passport: String,
    unverified: UnverifiedOrigin,
    pinned: (host: String) -> Boolean,
    onDone: (MoodleLaunchToken.Launch) -> Unit,
): WebView =
    WebView(context).apply {
        // Moodle's sign-in and launch pages run scripts; the page is the developer's own Moodle.
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url.toString()
                if (MoodleLaunchToken.isAppLink(url)) {
                    onDone(MoodleLaunchToken.read(url, site, passport))
                    return true
                }
                return !signInPageGoes(url, request.isForMainFrame, site)
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                if (MoodleSite.mayProceedPast(error.url, unverified, pinned)) handler.proceed() else handler.cancel()
            }

            // Every main-frame request, POSTs included, which shouldOverrideUrlLoading is not asked about.
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                if (!request.isForMainFrame || signInPageLoads(request.url.toString(), site)) return null
                return WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), "Only $site loads here.".byteInputStream())
            }
        }
    }

/**
 * Whether the sign-in page goes on to [url]: as the page, https on [origin] alone ([signInPageLoads]),
 * a redirect too; in a frame inside it, any https page. Nothing else: http, `intent:`, another app's
 * scheme go nowhere.
 */
internal fun signInPageGoes(url: String, mainFrame: Boolean, origin: String): Boolean =
    if (mainFrame) signInPageLoads(url, origin) else url.startsWith("https:", ignoreCase = true)

/** Whether the sign-in page loads [url] as its page: https on [origin], as [MoodleSite.originOf] writes it, alone. */
internal fun signInPageLoads(url: String, origin: String): Boolean =
    url.toHttpUrlOrNull()?.takeIf { it.scheme == "https" }?.let(MoodleSite::originOf) == origin

/** Expires each cookie the WebView holds for [site]: Moodle's session among them. */
private fun forgetCookies(site: String) {
    val cookies = CookieManager.getInstance()
    cookies.getCookie(site)?.split(';')
        ?.map { it.substringBefore('=').trim() }
        ?.filter { it.isNotEmpty() }
        ?.forEach { name -> cookies.setCookie(site, "$name=; Max-Age=0; Path=/; Secure") }
    cookies.flush()
}
