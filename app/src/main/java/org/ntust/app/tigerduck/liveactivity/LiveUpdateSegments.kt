package org.ntust.app.tigerduck.liveactivity

import app.tigerduck.liveupdates.DeviceSkin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.shared.AccentGradient

/**
 * What the Live Update draws of the accent's gradient. A notification takes one color, and keeps
 * the brand's (see [LiveActivityNotifier]); the one place Android takes several is a progress
 * bar's segments (`ProgressStyle`), which then run through the stops in order: the Live Update's
 * progressColors, which live-updates-compat shares the bar out among.
 */
internal object LiveUpdateSegments {

    /**
     * Whether a Live Update on this phone can show the gradient at all: only where it is drawn with
     * ProgressStyle, ColorOS's Live Alerts card ([DeviceSkin.cardHidesTextBehindClock], the flag
     * live-updates-compat picks that style by). Elsewhere it draws the legacy bar, which takes no
     * color of its own, and Settings offers no switch for it.
     */
    fun canShowGradient(skin: DeviceSkin = DeviceSkin.current()): Boolean = skin.cardHidesTextBehindClock

    /** The gradient the Live Update is handed: only while Settings' Live Updates switch is on, as on the iPhone. */
    fun accentOf(prefs: AppPreferences): AccentGradient? = prefs.deviceAccents.liveActivities

    private val changed = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /**
     * Fires when what the Live Update draws of the accent ([accentOf]) changes: its switch, or the
     * accent while the switch is on. [LiveActivityManager] reads the accent only as it refreshes,
     * so it refreshes on this, quietly. One stream for the process, as AccentSetting, which makes
     * the change, is built by AppState from the preferences alone.
     */
    val accentChanges: SharedFlow<Unit> = changed.asSharedFlow()

    fun accentChanged() {
        changed.tryEmit(Unit)
    }
}
