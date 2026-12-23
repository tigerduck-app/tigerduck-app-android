package org.ntust.app.tigerduck.files

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.webkit.WebSettings
import android.webkit.WebView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.ui.screen.files.FileViewerActivity
import org.ntust.app.tigerduck.ui.screen.files.lockDown
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class FileViewerRoutingTest {

    private val app = RuntimeEnvironment.getApplication()
    private val uri = Uri.parse("content://org.ntust.app.tigerduck.mailfiles/moodle_downloads/fake/B00015999-notes.pdf")
    private var elsewhere = 0

    private fun open(type: String, name: String) = FileViewer.open(app, uri, type, name) {
        elsewhere++
        true
    }

    @Test
    fun `a file the viewer shows opens in it`() {
        assertTrue(open("application/pdf", "B00015999-notes.pdf"))

        val started = shadowOf(app).nextStartedActivity
        assertEquals(FileViewerActivity::class.java.name, started.component?.className)
        assertEquals(uri, started.data)
        assertEquals("application/pdf", started.type)
        assertEquals("B00015999-notes.pdf", started.getStringExtra(FileViewer.EXTRA_NAME))
        assertEquals(ViewerKind.PDF.name, started.getStringExtra(FileViewer.EXTRA_KIND))
        assertEquals(0, elsewhere)
    }

    @Test
    fun `a tar gz moodle sends as application g-zip opens in the archive viewer`() {
        assertTrue(open("application/g-zip", "B00015999-code.tar.gz"))

        val started = shadowOf(app).nextStartedActivity
        assertEquals(FileViewerActivity::class.java.name, started.component?.className)
        assertEquals(ViewerKind.ARCHIVE.name, started.getStringExtra(FileViewer.EXTRA_KIND))
        assertEquals(0, elsewhere)
    }

    @Test
    fun `a file it doesn't show goes where it always went`() {
        assertTrue(open("application/msword", "B00015999-notes.doc"))

        assertNull(shadowOf(app).nextStartedActivity)
        assertEquals(1, elsewhere)
    }

    @Test
    fun `source code opens in the viewer, and an unknown file is tried in it`() {
        for ((name, kind) in listOf("B00015999-main.c" to ViewerKind.CODE, "output" to ViewerKind.TEXT_IF_READABLE)) {
            assertTrue(open("application/octet-stream", name))
            assertEquals(kind.name, shadowOf(app).nextStartedActivity.getStringExtra(FileViewer.EXTRA_KIND))
        }
        assertEquals(0, elsewhere)
    }

    @Test
    fun `an xml file leaves the viewer only through the share sheet, which runs nothing`() {
        for ((type, name, action) in listOf(
            Triple("application/xml", "data.xml", Intent.ACTION_SEND),
            Triple("text/plain", "data.xml", Intent.ACTION_SEND),
            Triple("application/octet-stream", "feed.rss", Intent.ACTION_SEND),
            Triple("application/octet-stream", "feed.atom", Intent.ACTION_SEND),
            Triple("application/octet-stream", "graph.rdf", Intent.ACTION_SEND),
            Triple("application/octet-stream", "map.KML", Intent.ACTION_SEND),
            Triple("application/octet-stream", "output", Intent.ACTION_VIEW),
            Triple("text/plain", "main.c", Intent.ACTION_VIEW),
        )) {
            @Suppress("DEPRECATION")
            assertEquals(name, action, FileViewer.leavingIntent(uri, type, name).getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!.action)
        }
    }

    @Test
    fun `a format the system knows as xml by its name is shared too`() {
        @Suppress("DEPRECATION")
        val inner = FileViewer.leavingIntent(uri, "application/octet-stream", "a.odd") { "application/odd+xml" }
            .getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND, inner.action)
    }

    @Test
    fun `a web page never opens in the viewer or in another app, only in the share sheet`() {
        assertTrue(open("text/html", "B00015999-page.html"))

        val started = shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, started.action)
        @Suppress("DEPRECATION")
        val wrapped = started.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND, wrapped.action)
        assertEquals(0, elsewhere)
    }

    @Test
    fun `an SVG picture is shared too, whoever opens it`() {
        assertTrue(open("image/svg+xml", "B00015999-figure.svg"))

        assertEquals(Intent.ACTION_CHOOSER, shadowOf(app).nextStartedActivity.action)
        assertEquals(0, elsewhere)
    }

    @Test
    fun `open in another app and share hand the file over through the chooser, readable once`() {
        val view = FileViewer.elsewhereIntent(uri, "application/pdf", "notes.pdf")
        val share = FileViewer.shareIntent(uri, "application/pdf", "notes.pdf")

        for ((chooser, action) in listOf(view to Intent.ACTION_VIEW, share to Intent.ACTION_SEND)) {
            assertEquals(Intent.ACTION_CHOOSER, chooser.action)
            @Suppress("DEPRECATION")
            val inner = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
            assertEquals(action, inner.action)
            assertEquals(uri, inner.clipData?.getItemAt(0)?.uri)
            assertTrue(inner.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        }
    }

    @Test
    fun `the office viewer's web view reaches nothing but its page`() {
        val settings: WebSettings = WebView(app).settings

        lockDown(settings)

        assertTrue(settings.javaScriptEnabled)
        assertFalse(settings.allowFileAccess)
        assertFalse(settings.allowContentAccess)
        assertTrue(settings.blockNetworkLoads)
        assertFalse(settings.domStorageEnabled)
        assertFalse(settings.javaScriptCanOpenWindowsAutomatically)
        assertFalse(settings.supportMultipleWindows())
    }
}
