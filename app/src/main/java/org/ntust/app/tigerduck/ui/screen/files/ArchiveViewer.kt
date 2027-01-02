package org.ntust.app.tigerduck.ui.screen.files

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.text.format.Formatter
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.moodle.MoodleFileLine
import org.ntust.app.tigerduck.files.ArchiveItem
import org.ntust.app.tigerduck.files.ArchiveLimits
import org.ntust.app.tigerduck.files.ArchiveListing
import org.ntust.app.tigerduck.files.ArchiveNames
import org.ntust.app.tigerduck.files.ArchiveNode
import org.ntust.app.tigerduck.files.ArchiveProblem
import org.ntust.app.tigerduck.files.ArchiveProblemException
import org.ntust.app.tigerduck.files.ArchiveSource
import org.ntust.app.tigerduck.files.ArchiveTree
import org.ntust.app.tigerduck.files.Archives
import org.ntust.app.tigerduck.files.FileOpening
import org.ntust.app.tigerduck.files.FileViewer
import org.ntust.app.tigerduck.files.FileViewing
import org.ntust.app.tigerduck.files.rar.IsolatedRar
import org.ntust.app.tigerduck.files.rar.RarProcesses
import org.ntust.app.tigerduck.ui.component.EmptyStateView
import org.ntust.app.tigerduck.ui.component.TigerDuckListItem
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodleDates
import org.ntust.app.tigerduck.util.fileProviderAuthority
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.OutputStream
import java.text.NumberFormat
import java.util.UUID
import kotlin.concurrent.thread

/**
 * An archive ([Archives]): what it holds, a folder at a time, each file with its size and date.
 * Tapping a file takes out only it, into this viewer's own folder in the cache, and opens it as a
 * downloaded file opens: in the viewer, an archive inside too, or in another app. One that can't
 * be taken out says why, offering the archive to another app. The folder goes when the viewer
 * does, not when it's only recreated; [onFailed] gets the reason an archive can't be listed, null
 * when there is none to give, and what it failed on.
 */
@Composable
internal fun ArchiveViewer(
    file: ViewedFile, onFailed: (reason: Int?, failure: ViewerFailure) -> Unit, onOpenElsewhere: () -> Unit, rar: RarOpener = ::IsolatedRar,
) {
    val context = LocalContext.current
    // Kept through a recreation, so the files already taken out are found again.
    val session = rememberSaveable(file.uri) { UUID.randomUUID().toString() }
    val folder = remember(session) { ArchiveCache.folder(context, session) }
    // The folder this archive was itself taken out into, when it was: another viewer's, held while this one is open too.
    val holding = remember(file.uri) {
        file.uri.takeIf { it.authority == fileProviderAuthority(context) }?.let { ArchiveCache.folderHolding(it.encodedPath, context.cacheDir) }
    }
    DisposableEffect(folder, holding) {
        ArchiveCache.open(folder)
        holding?.let(ArchiveCache::open)
        onDispose {
            holding?.let(ArchiveCache::close)
            val unheld = ArchiveCache.close(folder)
            if (unheld && context.findActivity()?.isChangingConfigurations != true) thread(name = "archive-cache") { folder.deleteRecursively() }
        }
    }

    var listing by remember(file.uri) { mutableStateOf<ArchiveListing?>(null) }
    val source = remember(file.uri) { lazy { context.archiveSource(file.uri, file.name, folder, rar) } }
    LaunchedEffect(file.uri) {
        try {
            listing = reading {
                ArchiveCache.sweep(ArchiveCache.root(context), keep = folder)
                Archives.list(source.value)
            }
        } catch (e: ArchiveProblemException) {
            onFailed(e.problem.reason(), ViewerFailure(e))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Damaged, gone, or not ours to read: no reason of our own to give, only the error.
            onFailed(null, ViewerFailure(e))
        }
    }
    val shown = listing ?: return Reading()

    var path by rememberSaveable(file.uri) { mutableStateOf("") }
    val nodes = remember(shown, path) { ArchiveTree.children(shown.items, path) }
    val scope = rememberCoroutineScope()
    var taking by remember { mutableStateOf<Job?>(null) }
    var problem by remember { mutableStateOf<ArchiveProblem?>(null) }
    val taken = remember(folder) { mutableMapOf<Int, File>() }

    // Back stops a file being taken out, then goes up a folder, before it leaves. The stopped job
    // lets go of its handle itself, once it has stopped, so no other starts beside it meanwhile.
    BackHandler(enabled = taking != null || path.isNotEmpty()) {
        taking?.cancel() ?: run { path = ArchiveTree.parent(path) }
    }

    fun open(item: ArchiveItem) {
        if (taking != null) return
        item.problem?.let { problem = it; return }
        taking = scope.launch {
            val self = coroutineContext[Job]
            try {
                val out = taken[item.index]?.takeIf { it.exists() } ?: reading {
                    folder.mkdirs()
                    Archives.extract(source.value, item, folder).also { ArchiveCache.trim(folder, newest = it) }
                }.also { taken[item.index] = it }
                openTaken(context, out, item)
            } catch (e: ArchiveProblemException) {
                problem = e.problem
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                problem = ArchiveProblem.BROKEN
            } finally {
                if (taking === self) taking = null
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        if (taking != null) LinearProgressIndicator(Modifier.fillMaxWidth()) else Spacer(Modifier.height(4.dp))
        if (path.isNotEmpty()) FolderBar(path) { path = ArchiveTree.parent(path) }
        if (nodes.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                EmptyStateView(Icons.Outlined.FolderZip, stringResource(R.string.file_viewer_archive_empty), message = null)
            }
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                items(nodes, key = { node -> if (node is ArchiveNode.File) "f${node.item.index}" else "d${(node as ArchiveNode.Folder).path}" }) { node ->
                    when (node) {
                        is ArchiveNode.Folder -> FolderRow(node) { path = node.path }
                        is ArchiveNode.File -> FileRow(node, enabled = taking == null) { open(node.item) }
                    }
                }
                if (shown.truncated) {
                    item {
                        Text(
                            stringResource(R.string.file_viewer_archive_truncated, NumberFormat.getIntegerInstance().format(shown.items.size)),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
            }
        }
    }

    problem?.let { CannotTakeOut(it, onDismiss = { problem = null }, onOpenElsewhere) }
}

/** Why a file tapped can't be taken out, with the archive offered to another app. */
@Composable
private fun CannotTakeOut(problem: ArchiveProblem, onDismiss: () -> Unit, onOpenElsewhere: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.file_viewer_cannot_show)) },
        text = problem.reason()?.let { reason -> { Text(stringResource(reason)) } },
        confirmButton = {
            TextButton(onClick = { onDismiss(); onOpenElsewhere() }) { Text(stringResource(R.string.file_viewer_open_elsewhere)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } },
    )
}

/** What reads a RAR archive, given how to open it: processes of its own ([IsolatedRar]), but for a test's. */
internal typealias RarOpener = (Context, archive: () -> ParcelFileDescriptor) -> RarProcesses

/** The folder being shown, under the bar, with the way up. */
@Composable
private fun FolderBar(path: String, onUp: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onUp) {
            Icon(Icons.Filled.ArrowUpward, contentDescription = stringResource(R.string.file_viewer_archive_up))
        }
        Text(
            path.replace("/", " › "),
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.StartEllipsis,
        )
    }
    HorizontalDivider()
}

@Composable
private fun FolderRow(folder: ArchiveNode.Folder, onClick: () -> Unit) {
    TigerDuckListItem(
        headlineContent = { Text(folder.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        leadingContent = { Icon(Icons.Outlined.Folder, contentDescription = stringResource(R.string.file_viewer_archive_folder)) },
        colors = rowColors(),
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
private fun FileRow(node: ArchiveNode.File, enabled: Boolean, onClick: () -> Unit) {
    val context = LocalContext.current
    val item = node.item
    val details = MoodleFileLine.of(
        date = item.modified?.let { MoodleDates.date(it / 1000) },
        size = item.size?.let { Formatter.formatShortFileSize(context, it) },
        fileName = node.name,
    )
    val reason = item.problem?.reason()?.let { stringResource(it) }
    TigerDuckListItem(
        headlineContent = { Text(node.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = if (details.isEmpty()) null else ({ Text(details) }),
        leadingContent = {
            val icon = when (item.problem) {
                ArchiveProblem.PASSWORD -> Icons.Outlined.Lock
                ArchiveProblem.LINK -> Icons.Outlined.Link
                else -> Icons.AutoMirrored.Outlined.InsertDriveFile
            }
            Icon(icon, contentDescription = reason)
        },
        colors = rowColors(),
        modifier = Modifier.clickable(enabled = enabled, onClick = onClick),
    )
}

/** Rows on the page's own background, as the other viewers show their content. */
@Composable
private fun rowColors() = ListItemDefaults.colors(containerColor = Color.Transparent)

/** What the viewer says about [ArchiveProblem], under "This file can't be shown here"; nothing for a damaged one. */
internal fun ArchiveProblem.reason(): Int? = when (this) {
    ArchiveProblem.PASSWORD -> R.string.file_viewer_archive_password
    ArchiveProblem.UNSUPPORTED -> R.string.file_viewer_archive_unsupported
    ArchiveProblem.TOO_LARGE -> R.string.file_viewer_archive_too_large
    ArchiveProblem.TOO_MANY -> R.string.file_viewer_archive_too_many
    ArchiveProblem.LINK -> R.string.file_viewer_archive_link
    ArchiveProblem.BROKEN -> null
}

/**
 * [block] off the main thread, stopped when the screen leaves or [ArchiveLimits.timeLimitMillis]
 * runs out, even inside a read: the thread is interrupted, which closes the file it reads. What
 * that interruption throws is the stop, not a damaged archive.
 */
private suspend fun <T> reading(block: () -> T): T =
    withTimeoutOrNull(ArchiveLimits().timeLimitMillis + 5_000) {
        runInterruptible(Dispatchers.IO) {
            try {
                block()
            } catch (e: Exception) {
                if (Thread.currentThread().isInterrupted) throw CancellationException("Stopped").apply { initCause(e) }
                throw e
            }
        }
    } ?: throw ArchiveProblemException(ArchiveProblem.TOO_LARGE)

/** Opens [file], taken out of an archive as [item], as a downloaded file of its name opens. */
private fun openTaken(context: Context, file: File, item: ArchiveItem) {
    val name = item.path.substringAfterLast('/')
    val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ArchiveNames.extension(name)) ?: "application/octet-stream"
    val uri = FileProvider.getUriForFile(context, fileProviderAuthority(context), file)
    val opened = FileViewer.open(context, uri, type, name) {
        val elsewhere = if (FileViewing.opening(type, name) == FileOpening.ShareOnly) FileViewer.shareIntent(uri, type, name)
        else FileViewer.elsewhereIntent(uri, type, name)
        runCatching { context.startActivity(elsewhere) }.isSuccess
    }
    if (!opened) Toast.makeText(context, R.string.browser_download_no_app, Toast.LENGTH_SHORT).show()
}

/**
 * [uri] as an archive: read where it is when it's a file, as the app's own downloads and the
 * system's are; a stream with no size, read once into [scratch], no larger than an archive may be.
 */
private fun Context.archiveSource(uri: Uri, name: String, scratch: File, rar: RarOpener): ArchiveSource {
    val descriptor = { contentResolver.openFileDescriptor(uri, "r") ?: throw FileNotFoundException(name) }
    val size = descriptor().use { it.statSize }
    if (size >= 0) return ArchiveSource(name, size, rar(this, descriptor)) { ParcelFileDescriptor.AutoCloseInputStream(descriptor()).channel }
    val copy = File(scratch, ArchiveCache.STREAM_COPY)
    val input = contentResolver.openInputStream(uri) ?: throw FileNotFoundException(name)
    input.use { copy.outputStream().use { out -> copyAtMost(it, out, ArchiveCache.MAX_STREAM_COPY_BYTES) } }
    val reading = rar(this) { ParcelFileDescriptor.open(copy, ParcelFileDescriptor.MODE_READ_ONLY) }
    return ArchiveSource.of(copy).let { ArchiveSource(name, it.size, reading, it.open) }
}

private fun copyAtMost(input: InputStream, output: OutputStream, limit: Long) {
    val buffer = ByteArray(64 shl 10)
    var copied = 0L
    while (true) {
        if (Thread.currentThread().isInterrupted) throw java.io.InterruptedIOException("Stopped")
        val read = input.read(buffer)
        if (read < 0) return
        copied += read
        if (copied > limit) throw ArchiveProblemException(ArchiveProblem.TOO_LARGE)
        output.write(buffer, 0, read)
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
