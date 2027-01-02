package org.ntust.app.tigerduck.ui.screen.files

import android.content.Context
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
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
import org.ntust.app.tigerduck.files.DecoderInstaller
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

/**
 * A video or a sound, in Media3's player with its own controls; a sound, which has no picture,
 * keeps them up under a note. Paused when the screen goes to the background, and released when it
 * closes; and paused once it is not the file [isShown], to stand there when it is again. A file the
 * phone's decoders do not play goes on with software ones ([SoftwarePlayback]), fetched by
 * [installer] where the app came without them.
 */
@Composable
internal fun MediaViewer(
    uri: Uri,
    audio: Boolean,
    isShown: Boolean = true,
    installer: DecoderInstaller = DecoderInstaller.None,
    onOpenElsewhere: () -> Unit = {},
    onFailed: (ViewerFailure) -> Unit,
) {
    val resume = rememberSaveable(uri, saver = Resume.Saver) { Resume(0L, true) }
    var software by rememberSaveable(uri) { mutableStateOf(false) }
    // What the phone's decoders failed on, which says more of the file than libVLC does.
    var refusal by remember(uri) { mutableStateOf<ViewerFailure?>(null) }
    var decoders by remember(uri) { mutableStateOf(DecodersInUse()) }
    if (software) {
        FetchedMedia(uri, audio, isShown, resume, installer, onOpenElsewhere) { onFailed(refusal ?: it) }
    } else {
        MediaGround(uri, decoders) {
            PhoneMedia(uri, audio, isShown, resume, { decoders = it(decoders) }, installer, onFailed) { failure ->
                refusal = failure
                software = true
            }
        }
    }
}

/**
 * The file on libVLC's software decoders, which [installer] fetches first where the app came without
 * them. It then plays if the download ended on the page [isShown], which was what it was for, and
 * else waits there to be played.
 */
@Composable
internal fun FetchedMedia(
    uri: Uri,
    audio: Boolean,
    isShown: Boolean,
    resume: Resume,
    installer: DecoderInstaller,
    onOpenElsewhere: () -> Unit,
    available: () -> Boolean = { SoftwarePlayback.available },
    open: (Context, Uri) -> SoftwareDecoder = ::VlcDecoder,
    onFailed: (ViewerFailure) -> Unit,
) {
    // Before there is a player too: a screen turned off as the download ends draws none until it is back on.
    PausedInBackground(resume)
    val onFetched = {
        // By the download's page, and left like a player's if it is swiped away before there is one.
        resume.wasShown = true
        resume.playing = true
    }
    NeedsDecoder(installer, isShown, onOpenElsewhere, onMissing = { resume.playing = false }, onFetched, available) {
        MediaGround(uri, DecodersInUse.LIBVLC) { SoftwareMedia(uri, audio, isShown, resume, open, onFailed) }
    }
}

/** The black page a player is on, with the [decoders] under a developer's sample. */
@Composable
private fun MediaGround(uri: Uri, decoders: DecodersInUse, player: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().background(Color.Black)) {
        Box(Modifier.weight(1f)) { player() }
        if (DecodersInUse.shownFor(uri)) DecoderLine(decoders)
    }
}

@Composable
private fun DecoderLine(decoders: DecodersInUse) {
    val said = remember(decoders) { decoders.describe() }
    Text(said, Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall, color = Color.White)
}

/**
 * The file on the phone's decoders. [onSoftware] hears of one they do not play and software might. One
 * they play in part plays on until libVLC is there, under a notice where that is to be fetched.
 */
@OptIn(UnstableApi::class)
@Composable
private fun PhoneMedia(
    uri: Uri,
    audio: Boolean,
    isShown: Boolean,
    resume: Resume,
    onDecoders: ((DecodersInUse) -> DecodersInUse) -> Unit,
    installer: DecoderInstaller,
    onFailed: (ViewerFailure) -> Unit,
    onSoftware: (ViewerFailure?) -> Unit,
) {
    val context = LocalContext.current
    val player = remember(uri) {
        // Another of the phone's decoders before software of our own, where it has one.
        ExoPlayer.Builder(context, DefaultRenderersFactory(context).setEnableDecoderFallback(true)).heardAlone().build().apply {
            setMediaItem(MediaItem.fromUri(uri), resume.at)
            setPlaybackSpeed(resume.speed)
            prepare()
            playWhenReady = resume.playing && isShown
        }
    }
    var partly by remember(player) { mutableStateOf(false) }
    fun toSoftware(failure: ViewerFailure?) {
        resume.keep(player)
        onSoftware(failure)
    }
    DisposableEffect(player) {
        // The track last chosen, for an error from the source: the player lets go of its own
        // formats before it says so.
        var lastTrack: Format? = null
        val failure = object : Player.Listener {
            override fun onTracksChanged(tracks: Tracks) {
                lastTrack = chosenTrack(tracks) ?: lastTrack
                if (!SoftwarePlayback.takesOver(tracks) || !SoftwarePlayback.reachable(installer)) return
                if (SoftwarePlayback.playsPartly(tracks)) partly = true else toSoftware(null)
            }

            override fun onPlayerError(error: PlaybackException) {
                val said = ViewerFailure(error, track = player.videoFormat ?: player.audioFormat ?: lastTrack)
                if (SoftwarePlayback.takesOver(error) && SoftwarePlayback.reachable(installer)) toSoftware(said) else onFailed(said)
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
    PausedInBackground(resume)
    PlayedWhileShown(player, isShown, resume)
    Box {
        MediaPage(player, audio)
        if (partly) PartlyPlayed(uri, installer, isShown) { toSoftware(null) }
    }
}

/** The file on libVLC's software decoders, which [open] makes: that takes a while, and the page may be gone from by then. */
@Composable
internal fun SoftwareMedia(
    uri: Uri,
    audio: Boolean,
    isShown: Boolean,
    resume: Resume,
    open: (Context, Uri) -> SoftwareDecoder = ::VlcDecoder,
    onFailed: (ViewerFailure) -> Unit,
) {
    val context = LocalContext.current
    val latestOnFailed by rememberUpdatedState(onFailed)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val player by produceState<SoftwarePlayer?>(null, uri) {
        var opened: Result<SoftwareDecoder>? = null
        try {
            // Made to the end even if the page closes meanwhile; the way back here then throws, so it is let go of below.
            withContext(NonCancellable + Dispatchers.IO) { opened = runCatching { open(context, uri) } }
            currentCoroutineContext().ensureActive()
        } catch (e: CancellationException) {
            opened?.getOrNull()?.release()
            throw e
        }
        val decoder = opened!!.getOrElse {
            latestOnFailed(ViewerFailure(it))
            return@produceState
        }
        val made = SoftwarePlayer(Looper.getMainLooper(), decoder, resume.at, playing = false, HeardAlone(context))
        made.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) = latestOnFailed(ViewerFailure(error))
        })
        made.setPlaybackSpeed(resume.speed)
        value = made
        awaitDispose { made.release() }
    }
    PlayedWhileShown(player, isShown, resume)
    val opened = player ?: return Reading()
    MediaPage(opened, audio) {
        // It took a while: under a share sheet by now, it does not start, nor take the phone's sound.
        if (lifecycle.currentState != Lifecycle.State.RESUMED) resume.playing = false
        opened.playWhenReady = resume.starts && isShown
        opened.prepare()
    }
}

/** [player]'s picture and controls; [onView] once the picture has a view to go to. */
@OptIn(UnstableApi::class)
@Composable
private fun MediaPage(player: Player, audio: Boolean, onView: () -> Unit = {}) {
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
                    keepScreenOnWhilePlaying(player)
                    if (audio) {
                        controllerShowTimeoutMs = 0
                        controllerHideOnTouch = false
                        setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                        setBackgroundColor(android.graphics.Color.TRANSPARENT)
                        showController()
                    }
                    onView()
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
