package org.ntust.app.tigerduck.ui.screen.settings.tabeditor

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import org.ntust.app.tigerduck.ui.component.FlashHighlight

/**
 * Whether the editor shows its example: not with the system playing no animations, nor with
 * TalkBack exploring by touch, where it would only get in the way. Either turned on while the
 * editor is open stops it at once.
 */
@Composable
internal fun rememberExamplesOn(): Boolean {
    val context = LocalContext.current.applicationContext
    var on by remember(context) { mutableStateOf(examplesOn(context)) }
    DisposableEffect(context) {
        val accessibility = context.getSystemService(AccessibilityManager::class.java)
        val exploring = AccessibilityManager.TouchExplorationStateChangeListener { on = examplesOn(context) }
        accessibility?.addTouchExplorationStateChangeListener(exploring)
        val animations = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                on = examplesOn(context)
            }
        }
        val scale = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
        context.contentResolver.registerContentObserver(scale, false, animations)
        // Read again now both listen: a change between the first read and here is not missed.
        on = examplesOn(context)
        onDispose {
            accessibility?.removeTouchExplorationStateChangeListener(exploring)
            context.contentResolver.unregisterContentObserver(animations)
        }
    }
    return on
}

private fun examplesOn(context: Context): Boolean =
    FlashHighlight.animationsOn(context) &&
        context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled != true
