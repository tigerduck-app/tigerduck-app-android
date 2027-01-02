package org.ntust.app.tigerduck.ui.screen.browser

import android.content.Context
import android.webkit.WebResourceResponse
import org.ntust.app.tigerduck.demo.DemoSchoolPages
import java.io.ByteArrayInputStream

/** What stands in for a request that must not go: a page stays as it was. */
internal fun noContent() =
    WebResourceResponse("text/plain", "utf-8", 204, "No Content", emptyMap(), ByteArrayInputStream(ByteArray(0)))

/**
 * What the browser answers itself in the demo, so that nothing it shows asks the school for anything
 * ([DemoSchoolPages.holds]), as the iPhone's `BrowserDemoPages` (tigerduck-app#1385). Asked before every
 * request, off the main thread.
 */
internal object DemoBrowserPages {
    /**
     * The answer to a request for [url] of the school's: the demo's page for the main frame, and nothing for
     * a page it has none of, which is [unreachable], or for what a page asks for. Null outside the demo and
     * for any other site's, which goes out.
     */
    fun answer(context: Context, url: String, isForMainFrame: Boolean, unreachable: () -> Unit): WebResourceResponse? {
        if (!DemoSchoolPages.holds(context, url)) return null
        if (!isForMainFrame) return noContent()
        val page = DemoSchoolPages.page(context, url) ?: return noContent().also { unreachable() }
        return WebResourceResponse("text/html", "utf-8", page.byteInputStream())
    }
}
