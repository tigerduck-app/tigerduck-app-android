package org.ntust.app.tigerduck.ui.component

import android.view.Window
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import java.util.WeakHashMap

/**
 * Holds the screen at full brightness while a code [isShown], as iOS's `brightensScreen`: handheld
 * scanners struggle with dim panels. The brightness before, which may be the phone's own
 * (`BRIGHTNESS_OVERRIDE_NONE`), is back once the last page or sheet that shows one is gone,
 * whichever of them went first.
 */
@Composable
internal fun BrightScreenForCode(isShown: Boolean) {
    val window = LocalActivity.current?.window
    DisposableEffect(window, isShown) {
        if (window == null || !isShown) {
            onDispose { }
        } else {
            BrightScreens.hold(window)
            onDispose { BrightScreens.release(window) }
        }
    }
}

/** The windows held bright, for the main thread. */
private object BrightScreens {
    private class Held(val before: Float, var by: Int = 0)

    private val held = WeakHashMap<Window, Held>()

    fun hold(window: Window) {
        held.getOrPut(window) { Held(window.attributes.screenBrightness) }.by++
        set(window, 1f)
    }

    fun release(window: Window) {
        val hold = held[window] ?: return
        if (--hold.by > 0) return
        held.remove(window)
        set(window, hold.before)
    }

    private fun set(window: Window, brightness: Float) {
        window.attributes = window.attributes.apply { screenBrightness = brightness }
    }
}
