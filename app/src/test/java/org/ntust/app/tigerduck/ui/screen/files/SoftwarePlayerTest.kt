package org.ntust.app.tigerduck.ui.screen.files

import android.app.Application
import android.os.Looper
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The software player as Media3's controls drive it, over a decoder that only notes what it is told. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SoftwarePlayerTest {

    internal class FakeDecoder : SoftwareDecoder {
        val told = mutableListOf<String>()
        var asked = 0
        override var positionMs = 0L
            get() = field.also { asked++ }
        lateinit var tell: (SoftwareDecoder.Event) -> Unit
        override fun listen(onEvent: (SoftwareDecoder.Event) -> Unit) { tell = onEvent }
        override fun open(atMs: Long, playing: Boolean) { positionMs = atMs; told += "open $atMs ${if (playing) "playing" else "paused"}" }
        override fun play() { told += "play" }
        override fun pause() { told += "pause" }
        override fun stop() { told += "stop" }
        override fun seekTo(ms: Long) { positionMs = ms; told += "seek $ms" }
        override fun setRate(rate: Float) { told += "rate $rate" }
        override fun show(on: Any?) { told += "show ${on != null}" }
        override fun release() { told += "release" }
    }

    private val decoder = FakeDecoder()
    private val heard = HeardAlone(RuntimeEnvironment.getApplication())

    private fun player(atMs: Long = 0, playing: Boolean = true) = SoftwarePlayer(Looper.getMainLooper(), decoder, atMs, playing, heard).apply { prepare() }

    private fun say(vararg events: SoftwareDecoder.Event) {
        events.forEach(decoder.tell)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private val started = arrayOf(SoftwareDecoder.Event.Length(10_000), SoftwareDecoder.Event.Ready)

    @Test
    fun `it goes on from where the phone's decoder gave up`() {
        val player = player(atMs = 4_000)
        assertEquals(listOf("open 4000 playing"), decoder.told)
        assertEquals(Player.STATE_BUFFERING, player.playbackState)
        assertEquals(4_000, player.currentPosition)

        say(*started)

        assertEquals(Player.STATE_READY, player.playbackState)
        assertTrue(player.isPlaying)
        assertEquals(10_000, player.duration)
    }

    @Test
    fun `a speed set before it opens is the one it opens at`() {
        val player = SoftwarePlayer(Looper.getMainLooper(), decoder, 0, true, heard)
        player.setPlaybackSpeed(1.5f)
        player.prepare()

        assertEquals(listOf("rate 1.5", "open 0 playing"), decoder.told)
        assertEquals(1.5f, player.playbackParameters.speed)
    }

    @Test
    fun `one that was paused stays so, and the controls play, pause and seek it`() {
        val player = player(playing = false)
        say(*started)
        assertFalse(player.isPlaying)

        player.play()
        player.seekTo(6_000)
        player.pause()
        player.setPlaybackSpeed(1.5f)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(listOf("open 0 paused", "play", "seek 6000", "pause", "rate 1.5"), decoder.told)
        assertEquals(6_000, player.currentPosition)
        assertEquals(1.5f, player.playbackParameters.speed)
    }

    @Test
    fun `while it waits for more of the file, it stands where it had come to`() {
        val player = player(atMs = 4_000)
        say(*started)
        decoder.positionMs = 7_000

        say(SoftwareDecoder.Event.Waiting)

        assertEquals(Player.STATE_BUFFERING, player.playbackState)
        assertEquals(7_000, player.currentPosition)
    }

    @Test
    fun `at its end it can be played again`() {
        val player = player()
        say(*started, SoftwareDecoder.Event.Ended)
        assertEquals(Player.STATE_ENDED, player.playbackState)
        assertEquals(10_000, player.currentPosition)
        decoder.told.clear()

        player.seekToDefaultPosition()
        player.play()
        say()

        assertEquals("a decoder at its end takes no seek: the file is opened again", listOf("open 0 playing"), decoder.told)
        assertEquals(Player.STATE_BUFFERING, player.playbackState)
    }

    @Test
    fun `the picture's size reaches the page, which shapes itself to it`() {
        val player = player()
        var uncovered = 0
        player.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() { uncovered++ }
        })
        say(*started, SoftwareDecoder.Event.Picture(1080, 1920))
        player.pause()
        say(SoftwareDecoder.Event.Ready)

        assertEquals(1080 to 1920, player.videoSize.width to player.videoSize.height)
        assertEquals("the page takes its cover off the picture, once", 1, uncovered)
    }

    @Test
    fun `a file it cannot decode either is an error of the encoding`() {
        val player = player()
        say(SoftwareDecoder.Event.Failed)

        assertNotNull(player.playerError)
        assertTrue(ViewerErrors.isUnsupportedEncoding(ViewerFailure(player.playerError)))
        assertEquals(PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED, player.playerError!!.errorCode)
    }

    @Test
    fun `letting it go lets the decoder go, and what it still says is not heard`() {
        val player = player()
        say(*started)
        player.release()
        assertEquals("release", decoder.told.last())

        // Asked where it stands, which a decoder let go of can no longer say.
        decoder.asked = 0
        say(SoftwareDecoder.Event.Waiting, SoftwareDecoder.Event.Failed)

        assertEquals(0, decoder.asked)
        assertEquals(null, player.playerError)
    }
}
