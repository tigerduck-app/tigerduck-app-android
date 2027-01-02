package org.ntust.app.tigerduck.ui.screen.files

import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Looper
import android.widget.ImageView
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.ui.PlayerView
import com.mikepenz.markdown.compose.LazyMarkdownSuccess
import com.mikepenz.markdown.m3.Markdown
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.files.TextPreview
import org.ntust.app.tigerduck.files.TextPreviews
import org.ntust.app.tigerduck.ui.openLink

/**
 * A picture: decoded no larger than [MAX_IMAGE_SIDE] on its longer side, so a camera's photo
 * fits in memory; an animated GIF or WebP plays. Pinch or double-tap to zoom, one finger moves.
 */
@Composable
internal fun ImageViewer(uri: Uri, onFailed: (ViewerFailure) -> Unit) {
    val context = LocalContext.current
    var drawable by remember(uri) { mutableStateOf<Drawable?>(null) }
    LaunchedEffect(uri) {
        drawable = runCatching {
            withContext(Dispatchers.IO) {
                ImageDecoder.decodeDrawable(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                    val longest = maxOf(info.size.width, info.size.height)
                    if (longest > MAX_IMAGE_SIDE) {
                        val scale = MAX_IMAGE_SIDE.toFloat() / longest
                        decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
                    }
                }
            }
        }.getOrElse { onFailed(ViewerFailure(it)); null }
    }
    val picture = drawable ?: return Reading()
    val zoom = remember(uri) { ZoomState() }
    HoldFileSwipe(zoom.scale > ZoomState.MIN)
    DisposableEffect(picture) {
        (picture as? AnimatedImageDrawable)?.start()
        onDispose { (picture as? AnimatedImageDrawable)?.stop() }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { ImageView(it).apply { scaleType = ImageView.ScaleType.FIT_CENTER } },
            update = { it.setImageDrawable(picture) },
            modifier = Modifier.fillMaxSize().zoomable(zoom, oneFingerPans = true),
        )
    }
}

private const val MAX_IMAGE_SIDE = 4096

/** Where a file stood, whether it played and how fast, kept when the screen is made again (a new display size) and from one player to the next. */
private class Resume(at: Long, playing: Boolean, var speed: Float = 1f) {
    var at by mutableLongStateOf(at)
    var playing by mutableStateOf(playing)

    /** Whether the app left the screen since: what is made for this screen after that waits to be played. */
    var left = false

    /** Whether the app is off the screen now, its place kept as it left. */
    var inBackground = false

    /** The player there is, for a page that is swiped away: it is saved as it goes, ahead of its player's release. */
    var player: () -> Player? = { null }

    fun keep(player: Player) {
        at = player.currentPosition
        playing = player.playWhenReady
        speed = player.playbackParameters.speed
    }

    /** A page swiped away comes back paused where it was; one saved with the app plays on if it did. */
    private fun saved(): List<Any> {
        if (!inBackground) {
            player()?.let(::keep)
            playing = false
        }
        return listOf(at, playing, speed)
    }

    companion object {
        val Saver = listSaver<Resume, Any>({ it.saved() }, { Resume(it[0] as Long, it[1] as Boolean, it[2] as Float) })
    }
}

/**
 * A video or a sound, in Media3's player with its own controls; a sound, which has no picture,
 * keeps them up under a note. Paused when the screen goes to the background, and released when it
 * closes; and paused once it is not the file [isShown], to stand there when it is again. A file the
 * phone's decoders do not play goes on with software ones ([SoftwarePlayback]).
 */
@Composable
internal fun MediaViewer(uri: Uri, audio: Boolean, isShown: Boolean = true, onFailed: (ViewerFailure) -> Unit) {
    val resume = rememberSaveable(uri, saver = Resume.Saver) { Resume(0L, true) }
    LaunchedEffect(isShown) { if (!isShown) resume.player()?.pause() }
    var software by rememberSaveable(uri) { mutableStateOf(false) }
    // What the phone's decoders failed on, which says more of the file than libVLC does.
    var refusal by remember(uri) { mutableStateOf<ViewerFailure?>(null) }
    var decoders by remember(uri) { mutableStateOf(DecodersInUse()) }
    Column(Modifier.fillMaxSize().background(Color.Black)) {
        Box(Modifier.weight(1f)) {
            if (software) {
                SoftwareMedia(uri, audio, resume) { onFailed(refusal ?: it) }
            } else {
                PhoneMedia(uri, audio, resume, { decoders = it(decoders) }, onFailed) { failure ->
                    refusal = failure
                    software = true
                }
            }
        }
        if (DecodersInUse.shownFor(uri)) DecoderLine(if (software) DecodersInUse.LIBVLC else decoders)
    }
}

@Composable
private fun DecoderLine(decoders: DecodersInUse) {
    val said = remember(decoders) { decoders.describe() }
    Text(said, Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall, color = Color.White)
}

/** The file on the phone's decoders. [onSoftware] hears of one they do not play and software might. */
@OptIn(UnstableApi::class)
@Composable
private fun PhoneMedia(
    uri: Uri,
    audio: Boolean,
    resume: Resume,
    onDecoders: ((DecodersInUse) -> DecodersInUse) -> Unit,
    onFailed: (ViewerFailure) -> Unit,
    onSoftware: (ViewerFailure?) -> Unit,
) {
    val context = LocalContext.current
    val player = remember(uri) {
        // Another of the phone's decoders before software of our own, where it has one.
        ExoPlayer.Builder(context, DefaultRenderersFactory(context).setEnableDecoderFallback(true)).build().apply {
            setMediaItem(MediaItem.fromUri(uri), resume.at)
            setPlaybackSpeed(resume.speed)
            prepare()
            playWhenReady = resume.playing
        }
    }
    DisposableEffect(player) {
        // The track last chosen, for an error from the source: the player lets go of its own
        // formats before it says so.
        var lastTrack: Format? = null
        fun toSoftware(failure: ViewerFailure?) {
            resume.keep(player)
            resume.left = false
            onSoftware(failure)
        }
        val failure = object : Player.Listener {
            override fun onTracksChanged(tracks: Tracks) {
                lastTrack = chosenTrack(tracks) ?: lastTrack
                if (SoftwarePlayback.takesOver(tracks) && SoftwarePlayback.available) toSoftware(null)
            }

            override fun onPlayerError(error: PlaybackException) {
                val said = ViewerFailure(error, track = player.videoFormat ?: player.audioFormat ?: lastTrack)
                if (SoftwarePlayback.takesOver(error) && SoftwarePlayback.available) toSoftware(said) else onFailed(said)
            }
        }
        player.addListener(failure)
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) =
                onDecoders { it.copy(video = decoderName) }

            override fun onAudioDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) =
                onDecoders { it.copy(sound = decoderName) }
        })
        onDispose {
            player.removeListener(failure)
            player.release()
        }
    }
    PausedInBackground({ player }, resume)
    MediaPage(player, audio)
}

/** The file on libVLC's software decoders. */
@Composable
private fun SoftwareMedia(uri: Uri, audio: Boolean, resume: Resume, onFailed: (ViewerFailure) -> Unit) {
    val context = LocalContext.current
    val latestOnFailed by rememberUpdatedState(onFailed)
    val player by produceState<SoftwarePlayer?>(null, uri) {
        var opened: Result<VlcDecoder>? = null
        try {
            // Made to the end even if the page closes meanwhile; the way back here then throws, so it is let go of below.
            withContext(NonCancellable + Dispatchers.IO) { opened = runCatching { VlcDecoder(context, uri) } }
            currentCoroutineContext().ensureActive()
        } catch (e: CancellationException) {
            opened?.getOrNull()?.release()
            throw e
        }
        val decoder = opened!!.getOrElse {
            latestOnFailed(ViewerFailure(it))
            return@produceState
        }
        val made = SoftwarePlayer(Looper.getMainLooper(), decoder, resume.at, resume.playing && !resume.left)
        made.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) = latestOnFailed(ViewerFailure(error))
        })
        made.setPlaybackSpeed(resume.speed)
        value = made
        awaitDispose { made.release() }
    }
    PausedInBackground({ player }, resume)
    player?.let { MediaPage(it, audio, prepares = true) } ?: Reading()
}

/** Pauses the [player] there is as the app leaves the screen, its place kept in [resume]; one still being made is made paused. */
@Composable
private fun PausedInBackground(player: () -> Player?, resume: Resume) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val latest by rememberUpdatedState(player)
    DisposableEffect(lifecycle) {
        // Stopped before the screen's state is saved, so the place is in it.
        val pause = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) resume.inBackground = false
            if (event != Lifecycle.Event.ON_STOP) return@LifecycleEventObserver
            latest()?.let {
                resume.keep(it)
                it.pause()
            }
            resume.left = true
            resume.inBackground = true
        }
        lifecycle.addObserver(pause)
        resume.player = { latest() }
        onDispose {
            lifecycle.removeObserver(pause)
            resume.player = { null }
        }
    }
}

/** [player]'s picture and controls. With [prepares] it opens its file only once the picture has a view to go to. */
@OptIn(UnstableApi::class)
@Composable
private fun MediaPage(player: Player, audio: Boolean, prepares: Boolean = false) {
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        if (audio) {
            Icon(
                Icons.Filled.MusicNote,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.5f),
                modifier = Modifier.size(96.dp),
            )
        }
        AndroidView(
            factory = {
                PlayerView(it).apply {
                    this.player = player
                    if (audio) {
                        controllerShowTimeoutMs = 0
                        controllerHideOnTouch = false
                        setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                        setBackgroundColor(android.graphics.Color.TRANSPARENT)
                        showController()
                    }
                    if (prepares) player.prepare()
                }
            },
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/** The video track [tracks] chose, else the sound's. */
@OptIn(UnstableApi::class)
private fun chosenTrack(tracks: Tracks): Format? {
    fun chosen(type: Int) = tracks.groups.filter { it.type == type }
        .firstNotNullOfOrNull { group -> (0 until group.length).firstOrNull(group::isTrackSelected)?.let(group::getTrackFormat) }
    return chosen(C.TRACK_TYPE_VIDEO) ?: chosen(C.TRACK_TYPE_AUDIO)
}

/**
 * Markdown, rendered; up to [TextPreviews.LIMIT_BYTES], with a line saying so when the file goes
 * on. A link opens as the Browser setting says, as an announcement's does.
 */
@Composable
internal fun MarkdownViewer(uri: Uri, browserPreference: String, onFailed: (ViewerFailure) -> Unit) {
    val context = LocalContext.current
    var preview by remember(uri) { mutableStateOf<TextPreview?>(null) }
    LaunchedEffect(uri) {
        preview = runCatching {
            withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(uri)?.use { TextPreviews.read(it) }
                    ?: throw java.io.FileNotFoundException("no stream")
            }
        }.getOrElse { onFailed(ViewerFailure(it)); null }
    }
    val text = preview ?: return Reading()
    val limit = android.text.format.Formatter.formatShortFileSize(context, TextPreviews.LIMIT_BYTES.toLong())
    val truncated = if (text.truncated) stringResource(R.string.file_viewer_text_truncated, limit) else null
    val handler = remember(context, browserPreference) {
        object : UriHandler {
            override fun openUri(uri: String) {
                openLink(context, uri, browserPreference)
            }
        }
    }
    CompositionLocalProvider(LocalUriHandler provides handler) {
        Column(Modifier.fillMaxSize()) {
            truncated?.let { TruncatedNote(it, MaterialTheme.colorScheme.onSurfaceVariant, Modifier.padding(16.dp)) }
            // Block by block in a lazy list, so a long file lays out only what shows.
            Markdown(
                content = text.text,
                modifier = Modifier.weight(1f),
                success = { state, components, modifier ->
                    LazyMarkdownSuccess(state, components, modifier, contentPadding = PaddingValues(16.dp))
                },
            )
        }
    }
}
