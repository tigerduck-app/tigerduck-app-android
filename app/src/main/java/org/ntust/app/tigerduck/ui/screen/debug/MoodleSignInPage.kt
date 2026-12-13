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
 * screen, where the developer signs in on Moodle's own form. The password goes to Moodle's page
 * alone. What may load as the page ([signInPageLoads]): https on the very origin entered, and
 * nothing else; `shouldInterceptRequest`, which sees a form's POST as well as a GET, answers any
 * other main-frame request with a refusal of its own, and `shouldOverrideUrlLoading` turns away
 * every other scheme. The Moodle app's link Moodle answers with, `moodlemobile://token=…`, is caught
 * there and read ([MoodleLaunchToken.read]): it never loads, and never leaves the app for another.
 * A page's images, scripts and styles go as the page asks. As in the TigerDuck browser, a POST's
 * 307 or 308 redirect reaches no callback before it goes: such a form could post on to another
 * address. Here that is the developer's own Moodle and password.
 *
 * The site's certificate is not verified, at the very origin entered alone, as for a debug build's
 * local Moodle everywhere ([MoodleSite.mayProceedPast]), so a new site on an IP address can be signed
 * in to before it is saved; any other certificate error is cancelled, as WebView does by itself.
 *
 * The site's cookies go before and after: Moodle hands out the private token only right after a
 * sign-in, and the seed user's session is not left for the TigerDuck browser, which shares this
 * WebView's cookies.
 */
@Composable
internal fun MoodleSignInPage(origin: HttpUrl, onDone: (MoodleLaunchToken.Launch) -> Unit, onCancel: () -> Unit) {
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
                        signInWebView(context, site, passport, unverified, onDone).apply { loadUrl(MoodleLaunchToken.launchUrl(origin, passport)) }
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
private fun signInWebView(context: Context, site: String, passport: String, unverified: UnverifiedOrigin, onDone: (MoodleLaunchToken.Launch) -> Unit): WebView =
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
                // An https page loads here, which shouldInterceptRequest holds to the site; anything
                // else (http, intent:, another app's scheme) goes nowhere.
                return !url.startsWith("https:", ignoreCase = true)
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                if (MoodleSite.mayProceedPast(error.url, unverified)) handler.proceed() else handler.cancel()
            }

            // Every main-frame request, POSTs included, which shouldOverrideUrlLoading is not asked about.
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                if (!request.isForMainFrame || signInPageLoads(request.url.toString(), site)) return null
                return WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), "Only $site loads here.".byteInputStream())
            }
        }
    }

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
