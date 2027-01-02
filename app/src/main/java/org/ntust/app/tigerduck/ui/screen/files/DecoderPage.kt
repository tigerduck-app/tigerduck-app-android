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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.files.DecoderInstaller
import org.ntust.app.tigerduck.ui.screen.browser.downloadProgress

/** [player] once libVLC is there to play with; until then the page that gets it ([DecoderPage]). */
@Composable
internal fun NeedsDecoder(
    installer: DecoderInstaller,
    onOpenElsewhere: () -> Unit,
    available: () -> Boolean = { SoftwarePlayback.available },
    player: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val download = remember(installer) { DecoderDownload(installer, scope, available = available) }
    LaunchedEffect(download) { download.look() }
    val state by download.state.collectAsStateWithLifecycle()
    when (state) {
        DecoderState.Ready -> player()
        // On the player's ground, which it nearly always goes on to.
        DecoderState.Looking -> Box(Modifier.fillMaxSize().background(Color.Black)) { Reading() }
        else -> DecoderPage(download, state, installer, onOpenElsewhere)
    }
}

/** The page of a [download] in its [state], with Play's own question over it when it has one. */
@Composable
internal fun DecoderPage(download: DecoderDownload, state: DecoderState, installer: DecoderInstaller, onOpenElsewhere: () -> Unit) {
    PlaysQuestion(download, state, installer)
    DecoderPage(state, onDownload = download::download, onCancel = download::cancel, onOpenElsewhere)
}

/** Has Play ask its own question when [download] is at it. */
@Composable
internal fun PlaysQuestion(download: DecoderDownload, state: DecoderState, installer: DecoderInstaller) {
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        if (it.resultCode != Activity.RESULT_OK) download.cancel()
    }
    val asks = state == DecoderState.Consent
    LaunchedEffect(asks) { if (asks && !installer.askConsent(consent)) download.giveUp() }
}

/** That the file needs a decoder the phone has not got, how far its download is, or that it failed. */
@Composable
internal fun DecoderPage(state: DecoderState, onDownload: () -> Unit, onCancel: () -> Unit, onOpenElsewhere: () -> Unit) {
    when (state) {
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
        DecoderState.Looking, DecoderState.Ready -> Unit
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
private fun OpenElsewhere(onClick: () -> Unit) {
    Spacer(Modifier.height(8.dp))
    OutlinedButton(onClick = onClick) { ButtonText(R.string.file_viewer_open_elsewhere) }
}

/** In the middle also where large text takes it over two lines. */
@Composable
internal fun ButtonText(text: Int) = Text(stringResource(text), textAlign = TextAlign.Center)

internal val announced = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
