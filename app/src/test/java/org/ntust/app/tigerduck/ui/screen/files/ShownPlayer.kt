package org.ntust.app.tigerduck.ui.screen.files

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView

/** The player on the screen, once there is one. To be asked for on the main thread. */
internal val Activity.shownPlayer: Player? get() = window.decorView.playerView()?.player

@OptIn(UnstableApi::class)
private fun View.playerView(): PlayerView? = when (this) {
    is PlayerView -> this
    is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).playerView() }
    else -> null
}
