package org.ntust.app.tigerduck.ui.component

import android.app.Application
import android.content.res.Resources
import android.util.AndroidRuntimeException
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** [newWebViewOrNull] (#834): a WebView that cannot load is null, not a crash. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class NewWebViewTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun `a provider that fails to load gives null`() {
        val web = newWebViewOrNull(context) {
            throw AndroidRuntimeException(Resources.NotFoundException("failed to redirect ResourcesImpl"))
        }
        assertNull(web)
    }

    @Test
    fun `a provider that fails to link gives null`() {
        assertNull(newWebViewOrNull(context) { throw NoClassDefFoundError("org/chromium/android_webview/AwContents") })
        assertNull(newWebViewOrNull(context) { throw ExceptionInInitializerError("WebViewChromiumFactoryProvider") })
    }

    @Test
    fun `a provider that loads gives the WebView`() {
        assertNotNull(newWebViewOrNull(context) { WebView(it) })
    }
}
