package org.ntust.app.tigerduck.ui.screen.browser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.util.replaceIosArg

/**
 * The ask before a file a page started is saved ([BrowserDialogs.offerDownload]): the file's name, cut
 * in the middle where it is long, so its last extension always shows, and the host it comes from. Save
 * starts it; Cancel, Back or a tap outside saves nothing.
 */
@Composable
internal fun BrowserDownloadDialog(dialog: PageDialog, actions: BrowserActions) {
    val cancel = { actions.answerDialog(dialog, confirmed = false, value = null) }
    AlertDialog(
        onDismissRequest = cancel,
        icon = { Icon(Icons.Filled.Download, contentDescription = null) },
        title = { Text(stringResource(R.string.browser_download_ask_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                    Text(
                        dialog.message,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.MiddleEllipsis,
                        modifier = Modifier.fillMaxWidth().padding(10.dp),
                    )
                }
                dialog.host?.let { Text(stringResource(R.string.browser_download_ask_message).replaceIosArg(1, it)) }
            }
        },
        confirmButton = {
            TextButton(onClick = { actions.answerDialog(dialog, confirmed = true, value = null) }) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onClick = cancel) { Text(stringResource(R.string.action_cancel)) } },
    )
}
