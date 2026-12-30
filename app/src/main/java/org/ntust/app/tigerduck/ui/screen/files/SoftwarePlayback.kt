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
     * Whether software may play what the phone's player stopped on with [error]: a decoder that is
     * missing, refuses the file or fails in it, or a container the player does not read. Not a
     * file that cannot be read at all.
     */
    fun takesOver(error: PlaybackException): Boolean = error.errorCode in PARSING_AND_DECODING

    /**
     * Whether the file has a picture or a sound the phone has no decoder for at all. The player
     * says nothing of those: it plays the rest, a sound over a black page.
     */
    fun takesOver(tracks: Tracks): Boolean =
        listOf(C.TRACK_TYPE_VIDEO, C.TRACK_TYPE_AUDIO).any { tracks.containsType(it) && !tracks.isTypeSupported(it, true) }

    /** Media3's codes for reading a container (3xxx) and for decoding (4xxx). */
    private val PARSING_AND_DECODING = 3000..4999

    /**
     * Whether libVLC is there for this phone: it is left out of the app for x86. Asked before
     * anything of libVLC's is touched, which ends the app's process when it cannot load itself.
     */
    val available: Boolean by lazy { loads(System::loadLibrary) }

    fun loads(load: (String) -> Unit): Boolean = try {
        listOf("c++_shared", "vlc").forEach(load)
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
