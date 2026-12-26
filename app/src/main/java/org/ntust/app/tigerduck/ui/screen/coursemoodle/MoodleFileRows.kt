// The rows a Moodle file, link or folder shows as, in a course's materials and under a post, and
// what a tap on one does: download with a progress ring, open the copy, or stop the download.

package org.ntust.app.tigerduck.ui.screen.coursemoodle

import android.content.Context
import android.text.format.Formatter
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.NorthEast
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.ArrowCircleDown
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.moodle.MoodleDownloadState
import org.ntust.app.tigerduck.data.moodle.MoodleFileKind
import org.ntust.app.tigerduck.data.moodle.MoodleFileLine
import org.ntust.app.tigerduck.data.moodle.MoodleMaterials
import org.ntust.app.tigerduck.network.model.moodle.MoodleFile
import org.ntust.app.tigerduck.ui.theme.ContentAlpha
import java.text.NumberFormat

/** The leading inset of a row's text, which the line between rows starts under. */
internal val MoodleRowTextInset: Dp = 16.dp + 28.dp + 16.dp

/** How far a folder's files sit in under it. */
internal val MoodleFolderIndent: Dp = 28.dp

/**
 * A file: an icon and colour by what it holds, its title, "date · size", and a mark for its
 * download, which a downloaded copy shows none of. A long press offers Share, "Open in Moodle"
 * and, for a downloaded copy, [onDelete].
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MoodleFileRow(
    title: String,
    file: MoodleFile,
    state: MoodleDownloadState,
    onTap: () -> Unit,
    onShare: () -> Unit,
    onOpenInMoodle: () -> Unit,
    onDelete: () -> Unit,
    indent: Dp = 0.dp,
) {
    val context = LocalContext.current
    val kind = MoodleFileKind.of(file.mimeType, file.name)
    val subline = remember(file) { fileSubline(context, file) }
    val cancel = stringResource(R.string.action_cancel)
    val shareLabel = stringResource(R.string.school_mail_attachment_share)
    val openLabel = stringResource(R.string.action_open_in_moodle)
    val deleteLabel = stringResource(R.string.moodle_downloaded_file_delete)
    val deleteCopy = onDelete.takeIf { state is MoodleDownloadState.Downloaded }
    val percent = (state as? MoodleDownloadState.Downloading)?.let {
        NumberFormat.getPercentInstance().format(it.progress.toDouble())
    }
    val failure = (state as? MoodleDownloadState.Failed)?.let { moodleErrorMessage(it.error) }
    var menu by remember { mutableStateOf(false) }
    Box {
        MoodleRowLayout(
            indent = indent,
            modifier = Modifier
                .combinedClickable(
                    role = Role.Button,
                    onLongClick = { menu = true },
                    onClick = onTap,
                )
                .clearAndSetSemantics {
                    role = Role.Button
                    contentDescription = title
                    stateDescription = listOfNotNull(subline, percent, failure).joinToString(", ")
                    customActions = listOfNotNull(
                        CustomAccessibilityAction(cancel) { onTap(); true }
                            .takeIf { state is MoodleDownloadState.Downloading },
                        CustomAccessibilityAction(shareLabel) { onShare(); true },
                        CustomAccessibilityAction(openLabel) { onOpenInMoodle(); true },
                        deleteCopy?.let { CustomAccessibilityAction(deleteLabel) { it(); true } },
                    )
                },
            icon = { Icon(kind.icon(), contentDescription = null, tint = kind.color(), modifier = Modifier.size(24.dp)) },
            // A downloaded copy shows no mark, as in the Files app, and its name takes the room.
            trailing = if (state is MoodleDownloadState.Downloaded) null else ({ DownloadMark(state) }),
        ) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                subline,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY),
            )
        }
        MoodleRowMenu(menu, onDismiss = { menu = false }, onShare = onShare, onOpenInMoodle = onOpenInMoodle, onDelete = deleteCopy)
    }
}

/** A web link: a teal link icon, its title, its site and an outward arrow. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MoodleLinkRow(
    title: String,
    url: String,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onOpenInMoodle: () -> Unit,
) {
    val site = remember(url) { MoodleMaterials.site(url) }
    val shareLabel = stringResource(R.string.school_mail_attachment_share)
    val openLabel = stringResource(R.string.action_open_in_moodle)
    var menu by remember { mutableStateOf(false) }
    Box {
        MoodleRowLayout(
            modifier = Modifier
                .combinedClickable(
                    role = Role.Button,
                    onLongClick = { menu = true },
                    onClick = onOpen,
                )
                .clearAndSetSemantics {
                    role = Role.Button
                    contentDescription = title
                    stateDescription = site
                    customActions = listOf(
                        CustomAccessibilityAction(shareLabel) { onShare(); true },
                        CustomAccessibilityAction(openLabel) { onOpenInMoodle(); true },
                    )
                },
            icon = { Icon(Icons.Outlined.Link, contentDescription = null, tint = MoodleTeal, modifier = Modifier.size(24.dp)) },
            trailing = {
                Icon(
                    Icons.Filled.NorthEast,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY),
                    modifier = Modifier.size(16.dp),
                )
            },
        ) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                site,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        MoodleRowMenu(expanded = menu, onDismiss = { menu = false }, onShare = onShare, onOpenInMoodle = onOpenInMoodle)
    }
}

/** Not a button: a folder only heads the files listed under it. */
@Composable
internal fun MoodleFolderRow(name: String, fileCount: Int) {
    val count = remember(fileCount) { NumberFormat.getIntegerInstance().format(fileCount) }
    val secondary = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY)
    MoodleRowLayout(
        modifier = Modifier.clearAndSetSemantics {
            contentDescription = name
            stateDescription = count
        },
        icon = { Icon(Icons.Filled.Folder, contentDescription = null, tint = secondary, modifier = Modifier.size(24.dp)) },
        trailing = { Text(count, style = MaterialTheme.typography.bodySmall, color = secondary) },
    ) {
        Text(
            name,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = secondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The trailing mark keeps its width however the text wraps, so the marks line up down a card. */
@Composable
private fun MoodleRowLayout(
    modifier: Modifier = Modifier,
    indent: Dp = 0.dp,
    icon: @Composable () -> Unit,
    trailing: (@Composable () -> Unit)?,
    text: @Composable () -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(start = 16.dp + indent, end = 12.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) { icon() }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) { text() }
        if (trailing != null) Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) { trailing() }
    }
}

@Composable
private fun DownloadMark(state: MoodleDownloadState) {
    when (state) {
        MoodleDownloadState.NotDownloaded -> Icon(
            Icons.Outlined.ArrowCircleDown,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY),
            modifier = Modifier.size(24.dp),
        )
        is MoodleDownloadState.Downloading -> Box(contentAlignment = Alignment.Center) {
            CircularProgressIndicator(
                progress = { state.progress },
                modifier = Modifier.size(22.dp),
                strokeWidth = 2.dp,
                trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f),
            )
            Icon(
                Icons.Filled.Stop,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(12.dp),
            )
        }
        is MoodleDownloadState.Downloaded -> Unit
        is MoodleDownloadState.Failed -> Icon(
            Icons.Filled.Error,
            contentDescription = null,
            tint = MoodleOrange,
            modifier = Modifier.size(24.dp),
        )
    }
}

@Composable
private fun MoodleRowMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    onShare: () -> Unit,
    onOpenInMoodle: () -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.school_mail_attachment_share)) },
            leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null) },
            onClick = {
                onDismiss()
                onShare()
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.action_open_in_moodle)) },
            leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null) },
            onClick = {
                onDismiss()
                onOpenInMoodle()
            },
        )
        if (onDelete != null) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.moodle_downloaded_file_delete), color = MaterialTheme.colorScheme.error) },
                leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                onClick = {
                    onDismiss()
                    onDelete()
                },
            )
        }
    }
}

/** "Date · size · type" ([MoodleFileLine]), the date with its year when it is not this year's. */
private fun fileSubline(context: Context, file: MoodleFile): String = MoodleFileLine.of(
    date = file.modified?.let { MoodleDates.date(it, System.currentTimeMillis()) },
    size = Formatter.formatShortFileSize(context, file.size), fileName = file.name,
)

/** The link icon's teal, as iOS draws it. */
internal val MoodleTeal = Color(0xFF30B0C7)

private fun MoodleFileKind.icon(): ImageVector = when (this) {
    MoodleFileKind.PDF -> Icons.Outlined.PictureAsPdf
    MoodleFileKind.DOCUMENT -> Icons.Outlined.Description
    MoodleFileKind.PRESENTATION -> Icons.Outlined.Slideshow
    MoodleFileKind.SPREADSHEET -> Icons.Outlined.TableChart
    MoodleFileKind.IMAGE -> Icons.Outlined.Image
    MoodleFileKind.VIDEO -> Icons.Outlined.Movie
    MoodleFileKind.AUDIO -> Icons.Outlined.AudioFile
    MoodleFileKind.ARCHIVE -> Icons.Outlined.FolderZip
    MoodleFileKind.TEXT -> Icons.AutoMirrored.Outlined.Article
    MoodleFileKind.OTHER -> Icons.AutoMirrored.Outlined.InsertDriveFile
}

/** The colours of iOS's file icons, readable on a light and a dark card alike. */
@Composable
private fun MoodleFileKind.color(): Color = when (this) {
    MoodleFileKind.PDF -> Color(0xFFE5483D)
    MoodleFileKind.DOCUMENT -> Color(0xFF2F7CF6)
    MoodleFileKind.PRESENTATION -> MoodleOrange
    MoodleFileKind.SPREADSHEET -> Color(0xFF30A84E)
    MoodleFileKind.IMAGE -> Color(0xFFA25BD8)
    MoodleFileKind.VIDEO, MoodleFileKind.AUDIO -> Color(0xFFF0457A)
    MoodleFileKind.ARCHIVE, MoodleFileKind.TEXT, MoodleFileKind.OTHER ->
        MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY)
}
