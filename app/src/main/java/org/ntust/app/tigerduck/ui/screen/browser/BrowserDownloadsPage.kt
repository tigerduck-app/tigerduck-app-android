package org.ntust.app.tigerduck.ui.screen.browser

import android.text.format.Formatter
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.browser.BrowserDownload
import org.ntust.app.tigerduck.ui.component.EmptyStateView
import org.ntust.app.tigerduck.util.replaceIosArg

/** The browser's downloads, earlier runs' saved files among them. One held offers to delete its file. */
@Composable
internal fun BrowserDownloadsPage(downloads: List<BrowserDownload>, actions: BrowserActions, onBack: (() -> Unit)?) {
    Column(Modifier.fillMaxWidth()) {
        PageTitle(stringResource(R.string.browser_downloads), onBack, Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        if (downloads.isEmpty()) EmptyStateView(Icons.Outlined.FileDownload, stringResource(R.string.browser_downloads_empty), message = null)
        // By its download, or a row's open menu would move on to the next file as one above it goes.
        downloads.forEach { key(it.id) { DownloadRow(it, actions) } }
    }
}

@Composable
private fun DownloadRow(download: BrowserDownload, actions: BrowserActions) {
    var showsMenu by remember { mutableStateOf(false) }
    val isDone = download.state == BrowserDownload.State.DONE
    val row = if (isDone) {
        Modifier.combinedClickable(
            onClickLabel = stringResource(R.string.browser_download_open),
            onLongClickLabel = stringResource(R.string.action_delete),
            onLongClick = { showsMenu = true },
            onClick = { actions.openDownload(download) },
        )
    } else {
        Modifier
    }
    Row(row.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.AutoMirrored.Filled.InsertDriveFile, contentDescription = null)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(download.fileName, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (download.state == BrowserDownload.State.RUNNING) {
                val total = download.total
                if (total != null && total > 0) {
                    LinearProgressIndicator(progress = { (download.bytes.toFloat() / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
            Text(downloadStatus(download), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        when (download.state) {
            BrowserDownload.State.RUNNING -> IconButton(onClick = { actions.cancelDownload(download.id) }) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.browser_download_cancel))
            }
            BrowserDownload.State.DONE -> TextButton(onClick = { actions.openDownload(download) }) { Text(stringResource(R.string.browser_download_open)) }
            else -> Unit
        }
        DropdownMenu(expanded = showsMenu, onDismissRequest = { showsMenu = false }, shape = RoundedCornerShape(12.dp)) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) },
                leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                onClick = {
                    showsMenu = false
                    actions.deleteDownload(download)
                },
            )
        }
    }
}

/** How far a download is, of its [total] once that is known. */
@Composable
internal fun downloadProgress(bytes: Long, total: Long?): String {
    val context = LocalContext.current
    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
    val amount = if (total != null && total > 0) "${size(bytes)} / ${size(total)}" else size(bytes)
    return stringResource(R.string.browser_download_progress).replaceIosArg(1, amount)
}

/** A download's state line: progress while it runs, its size once done. */
@Composable
internal fun downloadStatus(download: BrowserDownload): String {
    val context = LocalContext.current
    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
    return when (download.state) {
        BrowserDownload.State.RUNNING -> downloadProgress(download.bytes, download.total)
        BrowserDownload.State.DONE -> stringResource(R.string.browser_download_done).replaceIosArg(1, size(download.bytes))
        BrowserDownload.State.FAILED -> stringResource(R.string.browser_download_failed)
        BrowserDownload.State.CANCELLED -> stringResource(R.string.browser_download_canceled)
    }
}
