package org.ntust.app.tigerduck.ui.screen.files

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.Player

/** Where a file stood, whether it played and how fast, kept when the screen is made again (a new display size) and from one player to the next. */
internal class Resume(at: Long, playing: Boolean, var speed: Float = 1f) {
    var at by mutableLongStateOf(at)
    var playing by mutableStateOf(playing)

    /** Whether its page was shown yet: a player made before that waits for it, and its standing still says nothing of [playing]. */
    var wasShown = false

    /** Whether the player is to play, on a page that is shown. */
    val starts: Boolean get() = playing && !inBackground

    /** Whether the app is off the screen now, its place kept as it left. */
    var inBackground = false

    /** The player the page has, if any. A page swiped away is saved as it goes, ahead of its player's release. */
    var player: Player? = null

    /** One at its end goes on from the start, and only by the Play button, as it does in its own player. */
    fun keep(player: Player) {
        val isOver = player.playbackState == Player.STATE_ENDED
        at = if (isOver) 0 else player.currentPosition
        if (wasShown) playing = player.playWhenReady && !isOver
        speed = player.playbackParameters.speed
    }

    /** The app leaves the screen: its player is paused, and played on if the screen is made again. One still to come is not. */
    fun leave() {
        val leaving = player
        if (leaving == null) {
            playing = false
        } else {
            keep(leaving)
            leaving.pause()
        }
        inBackground = true
    }

    /** The app is back, on the same screen: what was paused stays so. */
    fun comeBack() {
        if (inBackground) playing = false
        inBackground = false
    }

    /** A page swiped away comes back paused where it was; one saved with the app plays on if it did. */
    private fun saved(): List<Any> {
        if (!inBackground) {
            player?.let(::keep)
            if (wasShown) playing = false
        }
        return listOf(at, playing, speed)
    }

    companion object {
        val Saver = listSaver<Resume, Any>({ it.saved() }, { Resume(it[0] as Long, it[1] as Boolean, it[2] as Float) })
    }
}

/** Pauses the player there is as the app leaves the screen, its place kept in [resume]; one still being made is made paused. */
@Composable
internal fun PausedInBackground(resume: Resume) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, resume) {
        // Stopped before the screen's state is saved, so the place is in it.
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) resume.comeBack()
            if (event == Lifecycle.Event.ON_STOP) resume.leave()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
}

/**
 * Plays what is to play once there is a [player] and its page [isShown], whichever comes last, and
 * pauses it once the page is not, to stand there when it is again.
 */
@Composable
internal fun PlayedWhileShown(player: Player?, isShown: Boolean, resume: Resume) {
    DisposableEffect(player) {
        resume.player = player
        onDispose { resume.player = null }
    }
    LaunchedEffect(player, isShown) {
        if (isShown) {
            resume.wasShown = true
            if (resume.starts) player?.play()
        } else {
            player?.pause()
            if (resume.wasShown) resume.playing = false
        }
    }
}
