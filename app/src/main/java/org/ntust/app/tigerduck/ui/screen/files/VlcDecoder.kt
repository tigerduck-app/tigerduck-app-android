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
    private val vlc = LibVLC(context.applicationContext, OPTIONS)
    private val player = MediaPlayer(vlc)
    private var file: ParcelFileDescriptor? = null
    private var onEvent: (SoftwareDecoder.Event) -> Unit = {}
    private var surface: SurfaceView? = null

    override val positionMs: Long get() = player.time.coerceAtLeast(0)

    /** libVLC sets its views going for one surface only: each new one, as after a visit to another app, is handed over here. */
    private val surfaces = object : SurfaceHolder.Callback {
        override fun surfaceCreated(holder: SurfaceHolder) {
            attach()
            // Drawn again at once, also while it is paused.
            if (player.hasMedia()) {
                player.setVideoTrackEnabled(true)
                player.time = player.time
            }
        }

        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = player.vlcVout.setWindowSize(width, height)

        override fun surfaceDestroyed(holder: SurfaceHolder) {
            player.setVideoTrackEnabled(false)
            player.vlcVout.detachViews()
        }
    }

    override fun listen(onEvent: (SoftwareDecoder.Event) -> Unit) {
        this.onEvent = onEvent
        player.setEventListener { event ->
            when (event.type) {
                MediaPlayer.Event.Buffering -> onEvent(if (event.buffering < FULL) SoftwareDecoder.Event.Waiting else SoftwareDecoder.Event.Ready)
                MediaPlayer.Event.Playing, MediaPlayer.Event.Paused -> onEvent(SoftwareDecoder.Event.Ready)
                MediaPlayer.Event.LengthChanged -> onEvent(SoftwareDecoder.Event.Length(event.lengthChanged))
                MediaPlayer.Event.Vout -> tellPicture()
                MediaPlayer.Event.EndReached -> onEvent(SoftwareDecoder.Event.Ended)
                MediaPlayer.Event.EncounteredError -> onEvent(SoftwareDecoder.Event.Failed)
            }
        }
    }

    private fun tellPicture() {
        val track = player.currentVideoTrack ?: return
        val (width, height) = SoftwarePlayback.shownSize(track.width, track.height, track.sarNum, track.sarDen, track.orientation)
        if (width > 0 && height > 0) onEvent(SoftwareDecoder.Event.Picture(width, height))
    }

    override fun open(atMs: Long, playing: Boolean) {
        player.stop()
        file?.close()
        // A descriptor of its own each time: libVLC reads on from where the last one stood.
        val opened = try {
            resolver.openFileDescriptor(uri, "r")
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
        file = opened
        if (opened == null) return onEvent(SoftwareDecoder.Event.Failed)
        val media = Media(vlc, opened.fileDescriptor)
        media.setHWDecoderEnabled(false, false)
        if (atMs > 0) media.addOption(":start-time=${atMs / MS_PER_SECOND}")
        if (!playing) media.addOption(":start-paused")
        player.media = media
        media.release()
        player.play()
    }

    override fun play() = player.play()

    override fun pause() {
        if (player.isPlaying) player.pause()
    }

    override fun stop() = player.stop()

    override fun seekTo(ms: Long) {
        player.time = ms
    }

    override fun setRate(rate: Float) = player.setRate(rate)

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
