package org.ntust.app.tigerduck.ui.screen.files

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.preferences.TextFileOptions
import org.ntust.app.tigerduck.files.DecoderInstaller
import org.ntust.app.tigerduck.files.ViewerKind
import org.ntust.app.tigerduck.ui.component.PageDefaults
import org.ntust.app.tigerduck.ui.component.PageScaffold

/**
 * A downloaded file, shown by its kind's viewer under a bar with Share or Save, Open in another
 * app, and a ⋮ for how text is shown. A file its viewer can't read says so, and why when the viewer
 * knows, then the error it failed on, with Open in another app beside it.
 */
@Composable
internal fun FileViewerScreen(
    file: ViewedFile,
    browserPreference: String,
    onBack: () -> Unit,
    onShare: () -> Unit,
    onOpenElsewhere: () -> Unit,
    textOptions: TextFileOptions = TextFileOptions(),
    onTextOptions: (TextFileOptions) -> Unit = {},
    /** A file only its bytes could say was text turned out not to be: another app has it instead. */
    onUnreadable: () -> Unit = onOpenElsewhere,
    /** False while a swipe only passes the file by; see [FilePager]. */
    isShown: Boolean = true,
    /** Where the decoder for a video or a sound the phone does not play comes from. */
    decoderInstaller: DecoderInstaller = DecoderInstaller.None,
) {
    var failed by rememberSaveable(file.uri) { mutableStateOf(false) }
    var reason by rememberSaveable(file.uri) { mutableStateOf<Int?>(null) }
    // Described as it happens, with the file's name and link to hide, and kept as text, which a
    // recreated screen can have back.
    var details by rememberSaveable(file.uri) { mutableStateOf<String?>(null) }
    var unsupportedEncoding by rememberSaveable(file.uri) { mutableStateOf(false) }
    val privateParts = remember(file) { ViewerErrors.privateParts(file.name, file.uri.toString(), file.uri.path) }
    fun failWith(failure: ViewerFailure) {
        val shown = ViewerErrors.shown(failure, privateParts)
        details = shown.details
        unsupportedEncoding = shown.unsupportedEncoding
        failed = true
    }
    val fail: (ViewerFailure) -> Unit = ::failWith
    // Once shown, it is there again as it comes back in, as it was left, a player paused.
    var wasShown by rememberSaveable(file.uri) { mutableStateOf(isShown) }
    if (isShown) SideEffect { wasShown = true }
    PageScaffold(
        title = file.name,
        onBack = onBack,
        oneLineTitle = true,
        actions = {
            IconButton(onClick = onShare) {
                Icon(Icons.Filled.Share, contentDescription = stringResource(R.string.school_mail_attachment_share))
            }
            IconButton(onClick = onOpenElsewhere) {
                Icon(
                    Icons.AutoMirrored.Filled.OpenInNew,
                    contentDescription = stringResource(R.string.file_viewer_open_elsewhere),
                )
            }
        },
        menu = if (file.kind.isText && !failed) textFileMenu(textOptions, onTextOptions) else null,
        // An activity of its own, so no host has padded the page.
        barWindowInsets = PageDefaults.systemBarWindowInsets,
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            if (!isShown && !wasShown && file.kind.waitsToBeShown) {
                Reading()
            } else if (failed) {
                CannotShow(reason, details?.let { ShownFailure(it, unsupportedEncoding) }, onOpenElsewhere)
            } else {
                when (file.kind) {
                    ViewerKind.PDF -> PdfViewer(file.uri, onFailed = fail)
                    ViewerKind.IMAGE -> ImageViewer(file.uri, onFailed = fail)
                    ViewerKind.VIDEO -> MediaViewer(file.uri, audio = false, isShown, decoderInstaller, onOpenElsewhere, onFailed = fail)
                    ViewerKind.AUDIO -> MediaViewer(file.uri, audio = true, isShown, decoderInstaller, onOpenElsewhere, onFailed = fail)
                    ViewerKind.TEXT, ViewerKind.CODE, ViewerKind.TEXT_IF_READABLE -> TextViewer(file, textOptions, isShown, onFailed = fail, onUnreadable)
                    ViewerKind.MARKDOWN -> MarkdownViewer(file.uri, browserPreference, onFailed = fail)
                    ViewerKind.DOCX, ViewerKind.PPTX -> OfficeViewer(file.uri, file.kind, onFailed = fail)
                    ViewerKind.ARCHIVE -> ArchiveViewer(file, onFailed = { why, failure -> reason = why; failWith(failure) }, onOpenElsewhere)
                }
            }
        }
    }
}

/** The page while a viewer reads its file. */
@Composable
internal fun Reading() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

/** A page that says something in place of the file, [message], with what there is to do about it under it. */
@Composable
internal fun ViewerNotice(message: String, messageModifier: Modifier = Modifier, below: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            Icons.AutoMirrored.Outlined.InsertDriveFile,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(48.dp),
        )
        Spacer(Modifier.height(16.dp))
        Text(message, messageModifier, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        below()
    }
}

/**
 * A file its viewer couldn't read: saying so, and why when [reason] says or the device can't
 * decode it, then the error itself, raw ([ViewerErrors]), so a screenshot of it says why; and
 * offering another app.
 */
@Composable
internal fun CannotShow(reason: Int?, shown: ShownFailure?, onOpenElsewhere: () -> Unit) {
    ViewerNotice(stringResource(R.string.file_viewer_cannot_show)) {
        if (reason != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(reason),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        if (shown?.unsupportedEncoding == true) {
            Spacer(Modifier.height(8.dp))
            // In English: libVLC plays nearly all of these, so few ever see it.
            Text(
                "This device can't play this video's format.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        if (shown != null) {
            Spacer(Modifier.height(16.dp))
            SelectionContainer {
                // A screenful on screen too, wrapped lines counted, so Open in another app stays near.
                Text(
                    shown.details,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = ViewerErrors.MAX_LINES,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        Spacer(Modifier.height(24.dp))
        Button(onClick = onOpenElsewhere) { Text(stringResource(R.string.file_viewer_open_elsewhere)) }
    }
}
