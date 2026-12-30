package org.ntust.app.tigerduck.ui.screen.files

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.view.SurfaceHolder
import android.view.SurfaceView
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import java.io.IOException

/**
 * libVLC's software decoders on the file at [uri]. Made off the main thread, as loading the library
 * takes a while, and only where [SoftwarePlayback.available].
 *
 * The picture is drawn with OpenGL, where libVLC brings an HDR video down to what a screen without
 * HDR shows (libplacebo, by its default curve); drawn straight to the page's surface, it would be
 * left washed out.
 */
internal class VlcDecoder(context: Context, private val uri: Uri) : SoftwareDecoder {
    private val resolver = context.applicationContext.contentResolver
    private val vlc = LibVLC(context.applicationContext, OPTIONS.toMutableList()) // which adds its own
    private val player = MediaPlayer(vlc)
    private var file: ParcelFileDescriptor? = null
    private var onEvent: (SoftwareDecoder.Event) -> Unit = {}
    private var surface: SurfaceView? = null

    /** The opening asked for before the page's view was ready: a picture with nowhere to go breaks off, and the frames after it with it. */
    private var waiting: Opening? = null

    /** Whether the file is open, which it no longer is at its end. */
    private var opened = false
    private var rate = 1f

    private data class Opening(val atMs: Long, val playing: Boolean)

    /**
     * Where it stands, while libVLC's own word is not to be had: after a seek, and in a file opened
     * paused. libVLC draws nothing for one that starts paused, and takes no pause while it opens, so
     * such a file runs unheard until its first picture is drawn: [drawing].
     */
    private var heldAt: Long? = null
    private var drawing = false
    private var muted = false

    /** Whether a drawn picture left libVLC itself further on than [heldAt]. */
    private var ranOn = false

    /** Whether it is to play, which libVLC's own word lags behind. */
    private var plays = false

    override val positionMs: Long get() = waiting?.atMs ?: heldAt ?: player.time.coerceAtLeast(0)

    /**
     * The page's surface goes while another app is in front, and the picture with it: the file is
     * let go of there and opened again where it stood, which draws that picture also while paused.
     */
    private val surfaces = object : SurfaceHolder.Callback {
        override fun surfaceCreated(holder: SurfaceHolder) = attach()

        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = player.vlcVout.setWindowSize(width, height)

        override fun surfaceDestroyed(holder: SurfaceHolder) {
            if (opened) open(positionMs, plays, later = true)
            player.stop()
            player.vlcVout.detachViews()
        }
    }

    override fun listen(onEvent: (SoftwareDecoder.Event) -> Unit) {
        this.onEvent = onEvent
        player.setEventListener { event ->
            if (drawing) mute()
            when (event.type) {
                MediaPlayer.Event.Buffering -> onEvent(if (event.buffering < FULL) SoftwareDecoder.Event.Waiting else SoftwareDecoder.Event.Ready)
                MediaPlayer.Event.Playing -> onEvent(SoftwareDecoder.Event.Ready)
                MediaPlayer.Event.Paused -> {
                    // Only now is there no sound left to come of a file that ran unheard.
                    if (!drawing) player.volume = FULL.toInt()
                    onEvent(SoftwareDecoder.Event.Ready)
                }
                MediaPlayer.Event.LengthChanged -> onEvent(SoftwareDecoder.Event.Length(event.lengthChanged))
                MediaPlayer.Event.Vout -> if (event.voutCount > 0) tellPicture()
                MediaPlayer.Event.TimeChanged -> when {
                    !drawing -> if (player.isPlaying) heldAt = null
                    hasDrawn() -> {
                        drawing = false
                        ranOn = true
                        player.pause()
                    }
                }
                MediaPlayer.Event.EndReached -> {
                    opened = false
                    onEvent(SoftwareDecoder.Event.Ended)
                }
                MediaPlayer.Event.EncounteredError -> onEvent(SoftwareDecoder.Event.Failed)
            }
        }
    }

    /** Whether a picture is on the page, as its output being there (Vout) does not yet say; a sound has none to wait for. */
    private fun hasDrawn(): Boolean {
        if (player.videoTracksCount <= 0) return true
        val media = player.media ?: return false
        return try {
            (media.stats?.displayedPictures ?: 0) > 0
        } finally {
            media.release()
        }
    }

    private fun runUnheard(from: Long) {
        heldAt = from
        drawing = true
        muted = false
        mute()
    }

    /** Tried until it takes: libVLC refuses while it has no sound output yet, which it makes as it fills its buffer. */
    private fun mute() {
        if (!muted) muted = player.setVolume(0) == 0
    }

    private fun letBeHeard() {
        drawing = false
        player.volume = FULL.toInt()
    }

    private fun tellPicture() {
        val track = player.currentVideoTrack ?: return
        val (width, height) = SoftwarePlayback.shownSize(track.width, track.height, track.sarNum, track.sarDen, track.orientation)
        if (width > 0 && height > 0) onEvent(SoftwareDecoder.Event.Picture(width, height))
    }

    override fun open(atMs: Long, playing: Boolean) = open(atMs, playing, later = !player.vlcVout.areViewsAttached())

    private fun open(atMs: Long, playing: Boolean, later: Boolean) {
        opened = false
        ranOn = false
        plays = playing
        if (later) {
            waiting = Opening(atMs, playing)
            return
        }
        waiting = null
        player.stop()
        file?.close()
        // A descriptor of its own each time: libVLC reads on from where the last one stood.
        val descriptor = try {
            resolver.openFileDescriptor(uri, "r")
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
        file = descriptor
        if (descriptor == null) return onEvent(SoftwareDecoder.Event.Failed)
        val media = Media(vlc, descriptor.fileDescriptor)
        media.setHWDecoderEnabled(false, false)
        if (atMs > 0) media.addOption(":start-time=${atMs / MS_PER_SECOND}")
        player.media = media
        media.release()
        heldAt = atMs
        if (playing) letBeHeard() else runUnheard(from = atMs)
        player.play()
        player.setRate(rate)
        opened = true
    }

    override fun play() {
        plays = true
        waiting?.let { waiting = it.copy(playing = true) } ?: run {
            letBeHeard()
            heldAt?.takeIf { ranOn }?.let { player.time = it }
            ranOn = false
            player.play()
        }
    }

    override fun pause() {
        plays = false
        waiting?.let { waiting = it.copy(playing = false) } ?: when {
            drawing || !opened -> Unit
            player.isPlaying -> player.pause()
            // Still opening.
            else -> runUnheard(from = positionMs)
        }
    }

    override fun stop() {
        waiting = null
        opened = false
        player.stop()
    }

    override fun seekTo(ms: Long) {
        waiting?.let { waiting = it.copy(atMs = ms) } ?: run {
            heldAt = ms
            ranOn = false
            player.time = ms
        }
    }

    override fun setRate(rate: Float) {
        this.rate = rate
        player.setRate(rate)
    }

    override fun show(on: Any?) {
        surface?.holder?.removeCallback(surfaces)
        player.vlcVout.detachViews()
        surface = on as? SurfaceView
        val holder = surface?.holder ?: return
        holder.addCallback(surfaces)
        // One made already tells nobody of it again.
        if (holder.surface.isValid) attach()
    }

    private fun attach() {
        val view = surface ?: return
        val vout = player.vlcVout
        if (vout.areViewsAttached()) return
        vout.setVideoView(view)
        vout.setWindowSize(view.width, view.height)
        vout.attachViews()
        waiting?.let { open(it.atMs, it.playing) }
    }

    override fun release() {
        onEvent = {}
        player.setEventListener(null)
        show(null)
        player.stop()
        player.release()
        vlc.release()
        file?.close()
        file = null
    }

    private companion object {
        const val FULL = 100f
        const val MS_PER_SECOND = 1000.0

        /** As VLC sets a phone of our Android versions: no deblocking of frames no other builds on. */
        val OPTIONS = listOf("--vout=gles2,none", "--avcodec-skiploopfilter", "1", "--no-video-title-show")
    }
}
