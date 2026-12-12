package org.ntust.app.tigerduck.ui.component

import android.content.Context
import android.util.Log
import android.webkit.WebView
import org.ntust.app.tigerduck.util.logSummary

/**
 * A new WebView from [create], or null when the system's WebView cannot load right now (#834).
 *
 * The first WebView a process makes loads the WebView provider, and a provider that fails to load
 * throws from the constructor: while the WebView package is updated or replaced under the running
 * app, for one, as `AndroidRuntimeException` around "failed to redirect ResourcesImpl". Thrown from
 * a Compose `AndroidView` factory, that takes the whole app down; the caller shows its own failure
 * instead, and may try again, as the next attempt usually finds the provider in place. A provider
 * the platform cannot link (`NoClassDefFoundError`, `ExceptionInInitializerError`) counts too; no
 * other `Error` is caught.
 */
internal fun newWebViewOrNull(context: Context, create: (Context) -> WebView = { WebView(it) }): WebView? =
    try {
        create(context)
    } catch (e: RuntimeException) {
        unavailable(e)
    } catch (e: LinkageError) {
        // A provider the platform cannot link: a missing class or a static initializer that threw.
        unavailable(e)
    }

private fun unavailable(e: Throwable): WebView? {
    Log.w(TAG, "WebView unavailable: ${e.logSummary()}")
    return null
}

private const val TAG = "NewWebView"
