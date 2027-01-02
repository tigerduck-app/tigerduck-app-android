package org.ntust.app.tigerduck.ui.screen.files

import android.app.Activity
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.files.DecoderInstaller
import org.ntust.app.tigerduck.ui.screen.browser.downloadProgress

/**
 * [player] once libVLC is there to play with; until then, as [onMissing] hears, the page that gets it
 * ([DecoderPage]). Only the page [isShown] goes to the store; a download goes on without it, and
 * [onFetched] hears of one that ends on the page in front.
 */
@Composable
internal fun NeedsDecoder(
    installer: DecoderInstaller,
    isShown: Boolean,
    onOpenElsewhere: () -> Unit,
    onMissing: () -> Unit = {},
    onFetched: () -> Unit = {},
    available: () -> Boolean = { SoftwarePlayback.available },
    player: @Composable () -> Unit,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val isShownNow by rememberUpdatedState(isShown)
    val download = rememberDecoderDownload(installer, isShown, available, onMissing) {
        if (isShownNow && lifecycle.currentState == Lifecycle.State.RESUMED) onFetched()
    }
    val state by download.state.collectAsStateWithLifecycle()
    if (state == DecoderState.Ready) player() else DecoderPage(download, state, installer, isShown, onOpenElsewhere)
}

/** The page's own [DecoderDownload], which looks for the libraries at once, and in the store once the page [isShown]. */
@Composable
internal fun rememberDecoderDownload(
    installer: DecoderInstaller,
    isShown: Boolean,
    available: () -> Boolean,
    onMissing: () -> Unit = {},
    onFetched: () -> Unit = {},
): DecoderDownload {
    val scope = rememberCoroutineScope()
    val download = remember(installer) { DecoderDownload(installer, scope, available = available, onMissing = onMissing, onFetched = onFetched) }
    LaunchedEffect(download, isShown) { if (download.state.value == DecoderState.Looking) download.look(isShown) }
    return download
}

/** The page of a [download] in its [state], with Play's own question over it when it has one. */
@Composable
internal fun DecoderPage(download: DecoderDownload, state: DecoderState, installer: DecoderInstaller, isShown: Boolean = true, onOpenElsewhere: (() -> Unit)?) {
    PlaysQuestion(download, state, installer, isShown)
    DecoderPage(state, onDownload = download::download, onCancel = download::cancel, onOpenElsewhere)
}

/** Has Play ask its own question when [download] is at it, on the page [isShown]. */
@Composable
internal fun PlaysQuestion(download: DecoderDownload, state: DecoderState, installer: DecoderInstaller, isShown: Boolean = true) {
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        if (it.resultCode != Activity.RESULT_OK) download.cancel()
    }
    val asks = isShown && state == DecoderState.Consent
    LaunchedEffect(asks) { if (asks) installer.askConsent(consent) }
}

/**
 * That the file needs a decoder the phone has not got, how far its download is, or that it failed.
 * Another app is offered by [onOpenElsewhere], where there is a file to open.
 */
@Composable
internal fun DecoderPage(state: DecoderState, onDownload: () -> Unit, onCancel: () -> Unit, onOpenElsewhere: (() -> Unit)?) {
    when (state) {
        // On the player's ground, which it nearly always goes on to.
        DecoderState.Looking -> Box(Modifier.fillMaxSize().background(Color.Black)) { Reading() }
        is DecoderState.Asking -> {
            val size = Formatter.formatShortFileSize(LocalContext.current, state.bytes)
            ViewerNotice(stringResource(R.string.file_viewer_decoder_needed, size), announced) {
                Spacer(Modifier.height(24.dp))
                Button(onClick = onDownload) { ButtonText(R.string.file_viewer_decoder_download) }
                OpenElsewhere(onOpenElsewhere)
            }
        }
        is DecoderState.Downloading -> Progress(state, onCancel)
        DecoderState.Consent -> Progress(DecoderState.Downloading(), onCancel)
        DecoderState.Failed -> ViewerNotice(stringResource(R.string.browser_download_failed), announced) {
            Spacer(Modifier.height(24.dp))
            Button(onClick = onDownload) { ButtonText(R.string.action_retry) }
            OpenElsewhere(onOpenElsewhere)
        }
        DecoderState.Ready -> Unit
    }
}

/**
 * TalkBack says once that the download began; after that the amount changes too often to be read
 * out, and the bar tells how far it is to whoever asks.
 */
@Composable
private fun Progress(state: DecoderState.Downloading, onCancel: () -> Unit) {
    ViewerNotice(downloadProgress(state.bytes, state.total), if (state.begins) announced else Modifier) {
        Spacer(Modifier.height(16.dp))
        DownloadBar(state, Modifier.widthIn(max = 480.dp).fillMaxWidth())
        Spacer(Modifier.height(24.dp))
        OutlinedButton(onClick = onCancel) { ButtonText(R.string.browser_download_cancel) }
    }
}

internal val DecoderState.Downloading.begins get() = bytes == 0L && total == null

@Composable
internal fun DownloadBar(state: DecoderState.Downloading, modifier: Modifier) {
    val total = state.total
    val label = stringResource(R.string.browser_download_progress_label)
    val bar = modifier.semantics { contentDescription = label }
    if (total != null && total > 0) {
        LinearProgressIndicator(progress = { (state.bytes.toFloat() / total).coerceIn(0f, 1f) }, modifier = bar)
    } else {
        LinearProgressIndicator(modifier = bar)
    }
}

@Composable
private fun OpenElsewhere(onClick: (() -> Unit)?) {
    if (onClick == null) return
    Spacer(Modifier.height(8.dp))
    OutlinedButton(onClick = onClick) { ButtonText(R.string.file_viewer_open_elsewhere) }
}

/** In the middle also where large text takes it over two lines. */
@Composable
internal fun ButtonText(text: Int) = Text(stringResource(text), textAlign = TextAlign.Center)

internal val announced = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
