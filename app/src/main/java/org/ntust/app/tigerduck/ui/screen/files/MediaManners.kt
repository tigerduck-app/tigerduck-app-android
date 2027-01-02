package org.ntust.app.tigerduck.ui.screen.files

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.view.View
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer

/**
 * Keeps the screen on while [player] plays, a sound too, as the page's controls are all there is to
 * it. Media3 leaves that to the app, and a screen that times out stops the page, which pauses it.
 */
internal fun View.keepScreenOnWhilePlaying(player: Player) {
    keepScreenOn = player.isUnderWay
    player.addListener(object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            keepScreenOn = player.isUnderWay
        }
    })
}

/** Whether it plays, or will by itself once it has read on, which [Player.isPlaying] leaves out. */
private val Player.isUnderWay: Boolean
    get() = playWhenReady && playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE &&
        (playbackState == Player.STATE_READY || playbackState == Player.STATE_BUFFERING)

/** The player gives way to a call or another app's sound, and pauses as the headphones come out. */
@OptIn(UnstableApi::class)
internal fun ExoPlayer.Builder.heardAlone(): ExoPlayer.Builder =
    setAudioAttributes(AudioAttributes.DEFAULT, true).setHandleAudioBecomingNoisy(true)

/**
 * What [heardAlone] has ExoPlayer do, for [SoftwarePlayer], which has to do it itself: it takes the
 * phone's sound before it plays and not as it has begun, gives it back once it plays no more, and
 * pauses ([onLost]) as another app takes the sound or the headphones come out. Main thread only.
 */
internal class HeardAlone(private val context: Context) {
    var onLost: () -> Unit = {}

    private val audio = context.getSystemService(AudioManager::class.java)
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(
            android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA).build(),
        )
        .setOnAudioFocusChangeListener { change -> if (change < 0) onLost() }
        .build()
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = onLost()
    }
    private var holds = false

    /** Whether the sound is the player's; refused, as during a call, it does not play over it. */
    fun hold(): Boolean {
        if (holds) return true
        holds = audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (holds) {
            val _ = ContextCompat.registerReceiver(
                context, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }
        return holds
    }

    fun letGo() {
        if (!holds) return
        holds = false
        val _ = audio.abandonAudioFocusRequest(focus)
        context.unregisterReceiver(noisy)
    }
}
