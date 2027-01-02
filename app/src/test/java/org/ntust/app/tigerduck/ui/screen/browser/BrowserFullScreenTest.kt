package org.ntust.app.tigerduck.ui.screen.browser

import android.app.Application
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/** A page's video over the whole screen and back, and the page while the browser is off screen. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class BrowserFullScreenTest {

    private val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    private val decor = activity.window.decorView as ViewGroup
    private val fullScreen = BrowserFullScreen(activity.window)
    private val before = decor.childCount

    private class Asked : WebChromeClient.CustomViewCallback {
        var ended = 0
        override fun onCustomViewHidden() { ended++ }
    }

    @Test
    fun `the page's view goes over everything, and Back ends it and tells the page once`() {
        val video = View(activity)
        val asked = Asked()

        fullScreen.show(video, asked)
        assertTrue(fullScreen.isShown)
        assertSame(decor.getChildAt(decor.childCount - 1), video.parent)

        fullScreen.leave()
        // The WebView tells of every end, the browser's own too.
        fullScreen.hide()

        assertFalse(fullScreen.isShown)
        assertNull(video.parent)
        assertEquals(before, decor.childCount)
        assertEquals(1, asked.ended)
    }

    @Test
    fun `a screen reader finds only the page's view meanwhile, and the browser as before after`() {
        val hidden = View(activity).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        decor.addView(hidden)
        val made = (0 until decor.childCount).map { decor.getChildAt(it).importantForAccessibility }

        fullScreen.show(View(activity), Asked())
        val covered = (0 until decor.childCount - 1).map { decor.getChildAt(it).importantForAccessibility }
        assertEquals(made.map { View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }, covered)
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO, decor.getChildAt(decor.childCount - 1).importantForAccessibility)

        fullScreen.leave()
        assertEquals(made, (0 until decor.childCount).map { decor.getChildAt(it).importantForAccessibility })
    }

    @Test
    fun `what would make the browser anew waits for the end, the last of it alone`() {
        val done = mutableListOf<String>()
        fullScreen.whenOver { done += "at once" }
        assertEquals(listOf("at once"), done)

        fullScreen.show(View(activity), Asked())
        fullScreen.whenOver { done += "turned" }
        fullScreen.whenOver { done += "turned back" }
        assertEquals(listOf("at once"), done)
        fullScreen.leave()
        assertEquals(listOf("at once", "turned back"), done)

        fullScreen.show(View(activity), Asked())
        fullScreen.leave()
        assertEquals(listOf("at once", "turned back"), done)
    }

    /** From the source, as `SyncWiringTest` does: the browser is not one a JVM test can build. */
    @Test
    fun `the browser made anew for a rotation is among what waits`() {
        val file = File("src/main/java/org/ntust/app/tigerduck/ui/screen/browser/InAppBrowserActivity.kt")
        val handler = file.readText().substringAfter("override fun onConfigurationChanged").substringBefore("\n    }\n")
        assertTrue(handler, Regex("""fullScreen\.whenOver \{ .*recreate\(\) }""").containsMatchIn(handler))
        assertEquals("one way to it", 2, handler.split("recreate()").size)
    }

    @Test
    fun `ended by the page, it goes, and the next one shows`() {
        val asked = Asked()
        fullScreen.show(View(activity), asked)
        fullScreen.hide()
        assertEquals(0, asked.ended)

        fullScreen.show(View(activity), Asked())
        assertTrue(fullScreen.isShown)
        assertEquals(before + 1, decor.childCount)
    }

    @Test
    fun `one asked for while another shows is refused`() {
        val first = View(activity)
        val second = Asked()
        fullScreen.show(first, Asked())
        fullScreen.show(View(activity), second)

        assertEquals(1, second.ended)
        assertEquals(before + 1, decor.childCount)
        assertTrue(first.parent != null)
    }

    @Test
    fun `the page is paused as the browser leaves the screen, not as it only loses focus, and goes on after`() {
        val web = WebView(activity)
        val screen = LifecycleRegistry.createUnsafe(activity)
        screen.addObserver(PausedWhileAway { web })
        screen.currentState = Lifecycle.State.RESUMED
        screen.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        assertFalse(shadowOf(web).wasOnPauseCalled())

        screen.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        assertTrue(shadowOf(web).wasOnPauseCalled())

        screen.handleLifecycleEvent(Lifecycle.Event.ON_START)
        assertTrue(shadowOf(web).wasOnResumeCalled())
    }
}
