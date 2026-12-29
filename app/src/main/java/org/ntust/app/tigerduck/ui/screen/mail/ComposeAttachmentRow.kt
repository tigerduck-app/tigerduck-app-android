package org.ntust.app.tigerduck.ui.screen.mail

import android.content.Context
import android.graphics.Bitmap
import android.media.ThumbnailUtils
import android.net.Uri
import android.text.format.Formatter
import android.util.Size
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.files.FileViewer
import org.ntust.app.tigerduck.files.ScriptedFiles

private val ThumbnailSide = 40.dp

/** A file of the mail being written, with a picture of a photo; a tap shows a picked one, and the × takes it out. */
@Composable
internal fun ComposeAttachmentRow(attachment: ComposeAttachment, removable: Boolean, onRemove: () -> Unit) {
    val context = LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier
                .weight(1f)
                .clickable(enabled = attachment.opensHere) { context.show(attachment) }
                .heightIn(min = ComposeRowHeight)
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Thumbnail(attachment)
            Column(Modifier.fillMaxWidth()) {
                Text(attachment.fileName, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                // An original (server) attachment's sizeBytes is already the *encoded* octet
                // count -- shown as an approximate decoded size (base64's 3/4 ratio) so the row
                // reads like the actual file size, not the wire size.
                val displaySize = if (attachment.source is ComposeAttachment.Source.Original) attachment.sizeBytes * 3 / 4 else attachment.sizeBytes
                Text(
                    Formatter.formatShortFileSize(context, displaySize),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
        }
        IconButton(onClick = onRemove, enabled = removable) {
            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.action_remove) + " " + attachment.fileName)
        }
    }
}

@Composable
private fun Thumbnail(attachment: ComposeAttachment) {
    val context = LocalContext.current
    val side = with(LocalDensity.current) { ThumbnailSide.roundToPx() }
    val isPhoto = attachment.contentType.startsWith("image/")
    val picture by produceState<Bitmap?>(null, attachment.id) {
        if (isPhoto) value = withContext(Dispatchers.IO) { runCatching { context.thumbnail(attachment, Size(side, side)) }.getOrNull() }
    }
    Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.size(ThumbnailSide)) {
        Box(contentAlignment = Alignment.Center) {
            when (val shown = picture) {
                null -> Icon(
                    if (isPhoto) Icons.Filled.Image else Icons.AutoMirrored.Filled.InsertDriveFile,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> Image(shown.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(ThumbnailSide))
            }
        }
    }
}

private fun Context.thumbnail(attachment: ComposeAttachment, size: Size): Bitmap? {
    val source = attachment.source as? ComposeAttachment.Source.Local ?: return null
    return source.kept?.let { ThumbnailUtils.createImageThumbnail(it, size, null) }
        ?: contentResolver.loadThumbnail(Uri.parse(attachment.id), size, null)
}

/**
 * Whether a tap shows it: one picked on this phone, whose id is its URI. One still in the mail it
 * came with opens from that mail, and a web page or SVG, whose scripts would run, stays closed.
 */
private val ComposeAttachment.opensHere: Boolean
    get() = source is ComposeAttachment.Source.Local && source.kept == null && !ScriptedFiles.isScriptedType(contentType) &&
        fileName.substringAfterLast('.', "").lowercase() !in ScriptedFiles.EXTENSIONS

private fun Context.show(attachment: ComposeAttachment) {
    runCatching {
        val uri = Uri.parse(attachment.id)
        FileViewer.open(this, uri, attachment.contentType, attachment.fileName) {
            startActivity(FileViewer.elsewhereIntent(uri, attachment.contentType, attachment.fileName))
            true
        }
    }.onFailure { Toast.makeText(this, R.string.school_mail_error_generic, Toast.LENGTH_SHORT).show() }
}
