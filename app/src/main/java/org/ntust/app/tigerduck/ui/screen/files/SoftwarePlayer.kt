package org.ntust.app.tigerduck.ui.screen.files

import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/** One file and the decoder that plays it, for [SoftwarePlayer]. Called, and heard from, on the main thread. */
internal interface SoftwareDecoder {
    sealed interface Event {
        data object Waiting : Event
        data object Ready : Event
        data object Ended : Event
        data object Failed : Event
        data class Length(val ms: Long) : Event
        data class Picture(val width: Int, val height: Int) : Event
    }

    val positionMs: Long

    fun listen(onEvent: (Event) -> Unit)

    /** Opens the file from its start again, at [atMs], at the rate last set. */
    fun open(atMs: Long, playing: Boolean)
    fun play()
    fun pause()
    fun stop()
    fun seekTo(ms: Long)
    fun setRate(rate: Float)

    /** Shows the picture [on] the page's view, or nowhere. */
    fun show(on: Any?)
    fun release()
}

/**
 * A [SoftwareDecoder] as a Media3 player, so the page keeps the controls it has for the phone's
 * own. It starts [atMs], [playing] or paused, once prepared. The decoder is told to play only while
 * [heard] has the phone's sound for it; refused that, the player is paused.
 */
@OptIn(UnstableApi::class)
internal class SoftwarePlayer(
    looper: Looper,
    private val decoder: SoftwareDecoder,
    atMs: Long,
    private var playing: Boolean,
    private val heard: HeardAlone,
) : SimpleBasePlayer(looper) {
    private var stage = Player.STATE_IDLE
    private var stoodAt = atMs
    private var lengthMs = C.TIME_UNSET
    private var picture = VideoSize.UNKNOWN
    /** Set for the one state that tells the page a picture is there, which it keeps covered until then. */
    private var showsFirst = false
    private var speed = PlaybackParameters.DEFAULT
    private var failure: PlaybackException? = null
    private var released = false

    init {
        heard.onLost = ::pause
        decoder.listen { event ->
            if (released) return@listen
            hear(event)
            letOthersBeHeard()
            invalidateState()
            showsFirst = false
        }
    }

    private fun hear(event: SoftwareDecoder.Event) {
        when (event) {
            SoftwareDecoder.Event.Waiting -> if (stage == Player.STATE_READY) {
                stoodAt = decoder.positionMs
                stage = Player.STATE_BUFFERING
            }
            SoftwareDecoder.Event.Ready -> if (stage == Player.STATE_BUFFERING) stage = Player.STATE_READY
            SoftwareDecoder.Event.Ended -> {
                stage = Player.STATE_ENDED
                stoodAt = lengthMs.takeIf { it != C.TIME_UNSET } ?: decoder.positionMs
            }
            SoftwareDecoder.Event.Failed -> {
                stoodAt = decoder.positionMs
                stage = Player.STATE_IDLE
                failure = PlaybackException("the software decoder could not play it", null, PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED)
            }
            is SoftwareDecoder.Event.Length -> if (event.ms > 0) lengthMs = event.ms
            is SoftwareDecoder.Event.Picture -> {
                picture = VideoSize(event.width, event.height)
                showsFirst = true
            }
        }
    }

    /** Where it is: the decoder's word while it runs, else where it was left. */
    private fun position(): Long = if (stage == Player.STATE_READY) decoder.positionMs else stoodAt

    override fun getState(): State = State.Builder()
        .setAvailableCommands(COMMANDS)
        .setPlaylist(
            listOf(
                MediaItemData.Builder(MEDIA_UID)
                    .setMediaItem(MediaItem.EMPTY)
                    .setIsSeekable(true)
                    .setDurationUs(if (lengthMs == C.TIME_UNSET) C.TIME_UNSET else lengthMs * 1000)
                    .build(),
            ),
        )
        .setPlayWhenReady(playing, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        .setPlaybackState(stage)
        .setPlayerError(failure)
        .setPlaybackParameters(speed)
        .setVideoSize(picture)
        .setNewlyRenderedFirstFrame(showsFirst)
        .setContentPositionMs(::position)
        .build()

    /** Whether the decoder is open, playing or paused. */
    private val isOpen get() = stage == Player.STATE_READY || stage == Player.STATE_BUFFERING

    /** Gives the sound back unless it plays, or will once it has read on. */
    private fun letOthersBeHeard() {
        if (!playing || !isOpen) heard.letGo()
    }

    private fun openAt(ms: Long) {
        playing = playing && heard.hold()
        stoodAt = ms
        stage = Player.STATE_BUFFERING
        failure = null
        decoder.open(ms, playing)
    }

    override fun handlePrepare() = done { if (stage == Player.STATE_IDLE) openAt(stoodAt) }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean) = done {
        if (playing == playWhenReady || (playWhenReady && isOpen && !heard.hold())) return@done
        playing = playWhenReady
        if (isOpen) if (playWhenReady) decoder.play() else decoder.pause()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int) = done {
        val target = if (positionMs == C.TIME_UNSET) 0 else positionMs
        when (stage) {
            // At its end the decoder has let the file go.
            Player.STATE_ENDED -> openAt(target)
            Player.STATE_IDLE -> stoodAt = target
            else -> {
                stoodAt = target
                decoder.seekTo(target)
            }
        }
    }

    override fun handleSetPlaybackParameters(playbackParameters: PlaybackParameters) = done {
        speed = PlaybackParameters(playbackParameters.speed)
        decoder.setRate(speed.speed)
    }

    override fun handleSetVideoOutput(videoOutput: Any) = done { decoder.show(videoOutput) }

    override fun handleClearVideoOutput(videoOutput: Any?) = done { decoder.show(null) }

    override fun handleStop() = done {
        stoodAt = position()
        stage = Player.STATE_IDLE
        decoder.stop()
    }

    override fun handleRelease() = done {
        released = true
        stage = Player.STATE_IDLE
        decoder.release()
    }

    private inline fun done(work: () -> Unit): ListenableFuture<*> {
        work()
        letOthersBeHeard()
        return Futures.immediateVoidFuture()
    }

    private companion object {
        const val MEDIA_UID = "file"

        val COMMANDS: Player.Commands = Player.Commands.Builder().addAll(
            Player.COMMAND_PLAY_PAUSE, Player.COMMAND_PREPARE, Player.COMMAND_STOP, Player.COMMAND_RELEASE,
            Player.COMMAND_SEEK_TO_DEFAULT_POSITION, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
            Player.COMMAND_SEEK_BACK, Player.COMMAND_SEEK_FORWARD, Player.COMMAND_SET_SPEED_AND_PITCH,
            Player.COMMAND_SET_VIDEO_SURFACE, Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_TIMELINE,
        ).build()
    }
}
