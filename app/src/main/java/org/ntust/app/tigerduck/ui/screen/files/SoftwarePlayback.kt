package org.ntust.app.tigerduck.ui.screen.files

import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi

/**
 * When the file viewer plays a file with decoders of its own, libVLC's (#544). As in VLC, the
 * phone's come first, being light on the battery, and a file they refuse is opened again with
 * software ones, where it stood.
 */
@OptIn(UnstableApi::class)
internal object SoftwarePlayback {

    /**
     * Whether software may play what the phone's player stopped on with [error]: anything, as a
     * phone's decoder fails in ways of its own, but a file that cannot be read at all.
     */
    fun takesOver(error: PlaybackException): Boolean = error.errorCode !in READING

    /**
     * Whether the file has a picture or a sound the phone has no decoder for at all. The player
     * says nothing of those: it plays the rest, a sound over a black page.
     */
    fun takesOver(tracks: Tracks): Boolean =
        listOf(C.TRACK_TYPE_VIDEO, C.TRACK_TYPE_AUDIO).any { tracks.containsType(it) && !tracks.isTypeSupported(it, true) }

    /** Media3's codes for reading a file (2xxx). */
    private val READING = 2000..2999

    /**
     * Whether libVLC is there for this phone: it is left out of the app for x86. Asked before
     * anything of libVLC's is touched, which ends the app's process when it cannot load itself.
     */
    val available: Boolean by lazy { loads(System::loadLibrary) }

    fun loads(load: (String) -> Unit): Boolean = try {
        listOf("c++_shared", "vlc", "vlcjni").forEach(load)
        true
    } catch (e: UnsatisfiedLinkError) {
        Log.w("SoftwarePlayback", "no software decoder: ${e.javaClass.simpleName}")
        false
    }

    /**
     * How large a picture shows, given its size as recorded, the shape of its pixels
     * ([sarNum] to [sarDen]) and VLC's number for its [orientation], from 4 on lying on its side.
     */
    fun shownSize(width: Int, height: Int, sarNum: Int, sarDen: Int, orientation: Int): Pair<Int, Int> {
        val wide = if (sarNum > 0 && sarDen > 0) (width.toLong() * sarNum / sarDen).toInt() else width
        return if (orientation >= FIRST_ON_ITS_SIDE) height to wide else wide to height
    }

    private const val FIRST_ON_ITS_SIDE = 4
}
