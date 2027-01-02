package org.ntust.app.tigerduck.ui.screen.browser

import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.children
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

/**
 * What a page shows over the whole screen, over all of [window] and with the system bars away, which
 * a swipe from the edge brings back for a moment. A WebView offers its pages full screen only where
 * its `WebChromeClient` takes this view. The browser handles a rotation itself, so the view stays
 * through one; what would make the browser anew waits for its end ([whenOver]).
 */
internal class BrowserFullScreen(private val window: Window) {
    private var frame: FrameLayout? = null
    private var callback: WebChromeClient.CustomViewCallback? = null

    /** What it covers, by what a screen reader made of each before. */
    private var covered = emptyMap<View, Int>()
    private var afterwards: (() -> Unit)? = null

    val isShown: Boolean get() = frame != null

    fun show(view: View, callback: WebChromeClient.CustomViewCallback) {
        // One at a time: another asked for meanwhile is told it is not shown.
        if (isShown) return callback.onCustomViewHidden()
        this.callback = callback
        covered = (window.decorView as ViewGroup).children.associateWith { it.importantForAccessibility }
        // Drawn over, it would still be read out and pressed by TalkBack.
        covered.keys.forEach { it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
        frame = FrameLayout(window.context).apply {
            setBackgroundColor(Color.BLACK)
            addView(view, MATCH)
            (window.decorView as ViewGroup).addView(this, MATCH)
        }
        bars().apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    /** Runs [work] at once, or as the full screen ends; of several given meanwhile, the last. */
    fun whenOver(work: () -> Unit) = if (isShown) afterwards = work else work()

    /** Back: the page is asked to end it, and the view is gone whatever the page does. */
    fun leave() {
        val asked = callback
        hide()
        asked?.onCustomViewHidden()
    }

    /** The page ended it, or the browser closes. */
    fun hide() {
        val shown = frame ?: return
        frame = null
        callback = null
        shown.removeAllViews()
        (window.decorView as ViewGroup).removeView(shown)
        covered.forEach { (view, before) -> view.importantForAccessibility = before }
        covered = emptyMap()
        bars().show(WindowInsetsCompat.Type.systemBars())
        afterwards.also { afterwards = null }?.invoke()
    }

    private fun bars() = WindowCompat.getInsetsController(window, window.decorView)

    private companion object {
        val MATCH = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }
}

/**
 * Tells [page] when the browser is off screen and back: a page in a phone's browser is hidden then
 * too, its animations stop, and what plays on is the engine's to decide, as it is there. By the
 * screen's stop, not its pause, so a page beside another app in split screen goes on.
 */
internal class PausedWhileAway(private val page: () -> WebView?) : DefaultLifecycleObserver {
    override fun onStop(owner: LifecycleOwner) {
        page()?.onPause()
    }

    override fun onStart(owner: LifecycleOwner) {
        page()?.onResume()
    }
}
