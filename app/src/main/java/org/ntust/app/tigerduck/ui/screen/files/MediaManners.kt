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
 * What [heardAlone] has ExoPlayer do, for a [player] that does not do it itself: holds the phone's
 * audio focus while it plays, and pauses it as another app takes that or the headphones come out.
 */
internal class HeardAlone(private val context: Context, private val player: Player) : Player.Listener {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(
            android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA).build(),
        )
        .setOnAudioFocusChangeListener { change -> if (change < 0) player.pause() }
        .build()
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = player.pause()
    }
    private var holds = false

    init {
        player.addListener(this)
        follow()
    }

    override fun onEvents(player: Player, events: Player.Events) = follow()

    private fun follow() = if (player.isUnderWay) hold() else letGo()

    /** Before the player is released. */
    fun close() {
        player.removeListener(this)
        letGo()
    }

    private fun hold() {
        if (holds) return
        // Refused, as during a call: it does not play over it.
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return player.pause()
        holds = true
        val _ = ContextCompat.registerReceiver(
            context, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    private fun letGo() {
        if (!holds) return
        holds = false
        val _ = audio.abandonAudioFocusRequest(focus)
        context.unregisterReceiver(noisy)
    }
}
