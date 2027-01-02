package org.ntust.app.tigerduck.ui.screen.files

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.view.SurfaceHolder
import android.view.SurfaceView
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import java.io.IOException
import java.util.concurrent.Executors

/**
 * libVLC's software decoders on the file at [uri]. Made off the main thread, as loading the library
 * takes a while, and only where [SoftwarePlayback.available].
 *
 * The picture is drawn with OpenGL, where libVLC brings an HDR video down to what a screen without
 * HDR shows (libplacebo, by its default curve); drawn straight to the page's surface, it would be
 * left washed out.
 *
 * libVLC ends a file by waiting for its own threads, which a slow phone may keep at one picture for
 * seconds, and as long it keeps waiting whoever asks it about the file or its view. So what it is told
 * goes through [commands], in the order given, and while it is [ending] a file the main thread, where
 * the rest is, asks nothing of it.
 */
internal class VlcDecoder(context: Context, private val uri: Uri) : SoftwareDecoder {
    private val resolver = context.applicationContext.contentResolver
    private val main = Handler(Looper.getMainLooper())
    private val vlc = LibVLC(context.applicationContext, OPTIONS.toMutableList()) // which adds its own
    private val player = MediaPlayer(vlc)
    private val commands = Executors.newSingleThreadExecutor { Thread(it, "VlcDecoder") }

    /** [commands]' own. */
    private var file: ParcelFileDescriptor? = null
    private var onEvent: (SoftwareDecoder.Event) -> Unit = {}
    private var surface: SurfaceView? = null

    /**
     * The opening asked for, until the page's view is there and the file before it ended: a picture
     * with nowhere to go breaks off, and the frames after it with it.
     */
    private var waiting: Opening? = null

    /** How many times over libVLC was told to end a file and has not yet: until then it gets no view and no other file. */
    private var ending = 0

    /** Whether the file is open, which it no longer is at its end; nothing is heard of one that is not. */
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
        override fun surfaceCreated(holder: SurfaceHolder) = goOn()

        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = player.vlcVout.setWindowSize(width, height)

        override fun surfaceDestroyed(holder: SurfaceHolder) {
            if (opened) waiting = Opening(positionMs, plays)
            end()
        }
    }

    override fun listen(onEvent: (SoftwareDecoder.Event) -> Unit) {
        this.onEvent = onEvent
        player.setEventListener { event ->
            if (!opened) return@setEventListener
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
                        commands.execute { player.pause() }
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

    override fun open(atMs: Long, playing: Boolean) {
        plays = playing
        waiting = Opening(atMs, playing)
        end()
    }

    /** Lets go of the file, and [goOn] from there once libVLC has. The view goes first, as it does without any wait only until then. */
    private fun end() {
        opened = false
        ranOn = false
        player.vlcVout.detachViews()
        ending++
        commands.execute {
            player.stop()
            file?.close()
            file = null
            main.post {
                ending--
                goOn()
            }
        }
    }

    /** Gives libVLC the page's view and the file [waiting] for it, as soon as it can take them. */
    private fun goOn() {
        val view = surface?.takeIf { it.holder.surface.isValid } ?: return
        if (ending > 0) return
        val vout = player.vlcVout
        if (!vout.areViewsAttached()) {
            vout.setVideoView(view)
            vout.setWindowSize(view.width, view.height)
            vout.attachViews()
        }
        val (atMs, playing) = waiting ?: return
        waiting = null
        heldAt = atMs
        if (playing) letBeHeard() else runUnheard(from = atMs)
        opened = true
        val rate = rate
        commands.execute { start(atMs, rate) }
    }

    /** On [commands]: the file from [atMs] on. */
    private fun start(atMs: Long, rate: Float) {
        // A descriptor of its own each time: libVLC reads on from where the last one stood.
        val descriptor = try {
            resolver.openFileDescriptor(uri, "r")
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
        file = descriptor
        if (descriptor == null) {
            main.post {
                opened = false
                onEvent(SoftwareDecoder.Event.Failed)
            }
            return
        }
        val media = Media(vlc, descriptor.fileDescriptor)
        media.setHWDecoderEnabled(false, false)
        if (atMs > 0) media.addOption(":start-time=${atMs / MS_PER_SECOND}")
        player.media = media
        media.release()
        player.play()
        player.setRate(rate)
    }

    override fun play() {
        plays = true
        waiting?.let { waiting = it.copy(playing = true) } ?: run {
            letBeHeard()
            val backTo = heldAt?.takeIf { ranOn }
            ranOn = false
            commands.execute {
                backTo?.let { player.time = it }
                player.play()
            }
        }
    }

    override fun pause() {
        plays = false
        waiting?.let { waiting = it.copy(playing = false) } ?: when {
            drawing || !opened -> Unit
            player.isPlaying -> commands.execute { player.pause() }
            // Still opening.
            else -> runUnheard(from = positionMs)
        }
    }

    override fun stop() {
        waiting = null
        end()
    }

    override fun seekTo(ms: Long) {
        waiting?.let { waiting = it.copy(atMs = ms) } ?: run {
            heldAt = ms
            ranOn = false
            commands.execute { player.time = ms }
        }
    }

    override fun setRate(rate: Float) {
        this.rate = rate
        commands.execute { player.setRate(rate) }
    }

    override fun show(on: Any?) {
        surface?.holder?.removeCallback(surfaces)
        player.vlcVout.detachViews()
        surface = on as? SurfaceView
        surface?.holder?.addCallback(surfaces)
        // One made already tells nobody of it again.
        goOn()
    }

    override fun release() {
        onEvent = {}
        player.setEventListener(null)
        show(null)
        commands.execute {
            player.stop()
            player.release()
            vlc.release()
            file?.close()
        }
        commands.shutdown() // once that is done
    }

    private companion object {
        const val FULL = 100f
        const val MS_PER_SECOND = 1000.0

        /**
         * As VLC sets a phone of our Android versions: no deblocking of frames no other builds on.
         *
         * No text on the picture, subtitles among it: to draw any, libVLC first reads every font on the
         * phone, which held up the first video for 20 seconds and more.
         */
        val OPTIONS = listOf("--vout=gles2,none", "--avcodec-skiploopfilter", "1", "--no-video-title-show", "--text-renderer=none")
    }
}
