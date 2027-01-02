package org.ntust.app.tigerduck.ui.screen.files

import android.app.Application
import android.content.Intent
import android.media.AudioManager
import android.os.Looper
import android.view.View
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The screen while a video or a sound plays, and what else on the phone makes it pause. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MediaMannersTest {

    private class StillDecoder : SoftwareDecoder {
        lateinit var tell: (SoftwareDecoder.Event) -> Unit
        override val positionMs = 0L
        override fun listen(onEvent: (SoftwareDecoder.Event) -> Unit) { tell = onEvent }
        override fun open(atMs: Long, playing: Boolean) = Unit
        override fun play() = Unit
        override fun pause() = Unit
        override fun stop() = Unit
        override fun seekTo(ms: Long) = Unit
        override fun setRate(rate: Float) = Unit
        override fun show(on: Any?) = Unit
        override fun release() = Unit
    }

    private val context: Application = RuntimeEnvironment.getApplication()
    private val audio = shadowOf(context.getSystemService(AudioManager::class.java))

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun playing(): Player {
        val decoder = StillDecoder()
        val player = SoftwarePlayer(Looper.getMainLooper(), decoder, 0, true).apply { prepare() }
        decoder.tell(SoftwareDecoder.Event.Ready)
        idle()
        assertTrue(player.isPlaying)
        return player
    }

    @Test
    fun `the screen stays on while it plays, and only then`() {
        val player = playing()
        val page = View(context)
        page.keepScreenOnWhilePlaying(player)
        assertTrue(page.keepScreenOn)

        player.pause()
        idle()
        assertFalse(page.keepScreenOn)

        player.play()
        idle()
        assertTrue(page.keepScreenOn)
    }

    @Test
    fun `the software player pauses for a call, and holds the sound only while it plays`() {
        val player = playing()
        val _ = HeardAlone(context, player)
        val asked = audio.lastAudioFocusRequest.audioFocusRequest
        assertNotNull(asked)

        audio.lastAudioFocusRequest.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        idle()

        assertFalse(player.isPlaying)
        assertEquals(asked, audio.lastAbandonedAudioFocusRequest)
    }

    @Test
    fun `the software player pauses as the headphones come out, and listens no more once closed`() {
        val player = playing()
        val heard = HeardAlone(context, player)
        context.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        idle()
        assertFalse(player.isPlaying)

        player.play()
        idle()
        heard.close()
        context.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        idle()
        assertTrue(player.isPlaying)
    }

    @Test
    fun `headphones that come out while it reads on pause it too`() {
        val decoder = StillDecoder()
        val player = SoftwarePlayer(Looper.getMainLooper(), decoder, 0, true).apply { prepare() }
        val page = View(context)
        page.keepScreenOnWhilePlaying(player)
        val _ = HeardAlone(context, player)
        decoder.tell(SoftwareDecoder.Event.Ready)
        idle()
        decoder.tell(SoftwareDecoder.Event.Waiting)
        idle()
        assertEquals(Player.STATE_BUFFERING, player.playbackState)
        assertTrue(page.keepScreenOn)
        assertNull("the sound is still held", audio.lastAbandonedAudioFocusRequest)

        context.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        idle()
        decoder.tell(SoftwareDecoder.Event.Ready)
        idle()

        assertFalse(player.playWhenReady)
        assertFalse(player.isPlaying)
        assertFalse(page.keepScreenOn)
    }

    @Test
    fun `refused the sound, as during a call, it does not play`() {
        audio.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        val player = playing()
        val _ = HeardAlone(context, player)
        idle()

        assertFalse(player.isPlaying)
        assertNull(audio.lastAbandonedAudioFocusRequest)
    }

    @Test
    fun `the phone's player is heard as media`() {
        val player = ExoPlayer.Builder(context).heardAlone().build()
        assertEquals(C.USAGE_MEDIA, player.audioAttributes.usage)
        player.release()
    }
}
