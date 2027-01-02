package org.ntust.app.tigerduck.ui.screen.files

import android.net.Uri
import android.text.format.Formatter
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.files.DecoderInstaller
import org.ntust.app.tigerduck.ui.screen.browser.downloadProgress

/**
 * Over a player that plays the file at [uri] only in part: [onReady] once libVLC is there, at once
 * where it is already, and until then a notice that offers it. Closing the notice leaves the file as
 * it plays, but a download begun goes on, and so does what comes of it.
 */
@Composable
internal fun PartlyPlayed(uri: Uri, installer: DecoderInstaller, available: () -> Boolean = { SoftwarePlayback.available }, onReady: () -> Unit) {
    val scope = rememberCoroutineScope()
    val download = remember(installer) { DecoderDownload(installer, scope, available = available) }
    LaunchedEffect(download) { download.look() }
    val state by download.state.collectAsStateWithLifecycle()
    val latestOnReady by rememberUpdatedState(onReady)
    LaunchedEffect(state) { if (state == DecoderState.Ready) latestOnReady() }
    PlaysQuestion(download, state, installer)
    var closed by rememberSaveable(uri) { mutableStateOf(false) }
    if (!closed) DecoderNotice(state, download::download, download::cancel) { closed = true }
}

/** What [DecoderPage] says, small, at the top of a player that goes on under it. */
@Composable
internal fun DecoderNotice(state: DecoderState, onDownload: () -> Unit, onCancel: () -> Unit, onClose: () -> Unit) {
    val (said, action, onAction) = when (state) {
        is DecoderState.Asking -> Triple(
            stringResource(R.string.file_viewer_decoder_partly, Formatter.formatShortFileSize(LocalContext.current, state.bytes)),
            R.string.file_viewer_decoder_download, onDownload,
        )
        is DecoderState.Downloading -> Triple(downloadProgress(state.bytes, state.total), R.string.browser_download_cancel, onCancel)
        DecoderState.Consent -> Triple(downloadProgress(0, null), R.string.browser_download_cancel, onCancel)
        DecoderState.Failed -> Triple(stringResource(R.string.browser_download_failed), R.string.action_retry, onDownload)
        DecoderState.Looking, DecoderState.Ready -> return
    }
    val progress = state as? DecoderState.Downloading
    Box(Modifier.fillMaxSize().padding(8.dp), contentAlignment = Alignment.TopCenter) {
        Surface(
            Modifier.widthIn(max = 480.dp).fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            // Large text on a phone on its side is taller than the page.
            Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, bottom = 4.dp)) {
                Row {
                    Text(
                        said,
                        (if (progress == null || progress.begins) announced else Modifier).weight(1f).padding(top = 12.dp),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.action_close)) }
                }
                if (progress != null) DownloadBar(progress, Modifier.fillMaxWidth().padding(top = 8.dp, end = 16.dp))
                TextButton(onClick = onAction, modifier = Modifier.align(Alignment.End).padding(end = 8.dp)) { ButtonText(action) }
            }
        }
    }
}
