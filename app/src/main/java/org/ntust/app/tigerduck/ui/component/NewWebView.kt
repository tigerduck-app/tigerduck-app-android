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
 * instead, and may try again, as the next attempt usually finds the provider in place.
 */
internal fun newWebViewOrNull(context: Context, create: (Context) -> WebView = { WebView(it) }): WebView? =
    try {
        create(context)
    } catch (e: RuntimeException) {
        Log.w(TAG, "WebView unavailable: ${e.logSummary()}")
        null
    }

private const val TAG = "NewWebView"
