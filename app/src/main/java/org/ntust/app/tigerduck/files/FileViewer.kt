package org.ntust.app.tigerduck.files

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import org.ntust.app.tigerduck.ui.screen.files.FileViewerActivity
import org.ntust.app.tigerduck.ui.screen.files.FilesBeside
import org.ntust.app.tigerduck.ui.screen.files.ViewedFile

/** A file on the phone to open, by its address, type and name. */
data class FileToOpen(val uri: Uri, val mimeType: String, val name: String)

/**
 * Opens a downloaded file: in the app's own viewer when [FileViewing] says it can show it,
 * otherwise as the caller always has, in another app or the share sheet ([elsewhere]).
 */
object FileViewer {
    const val EXTRA_NAME = "org.ntust.app.tigerduck.files.NAME"
    const val EXTRA_KIND = "org.ntust.app.tigerduck.files.KIND"

    /**
     * Shows [uri], a file of the app's own or a download it saved, named [name] and typed
     * [mimeType], in the viewer if it can; [elsewhere] otherwise. Returns whether something opened.
     * The viewer swipes on to the files [beside] it that it can show too, in their order, which
     * has this one among them.
     */
    fun open(
        context: Context, uri: Uri, mimeType: String, name: String,
        beside: List<FileToOpen> = emptyList(), elsewhere: () -> Boolean,
    ): Boolean {
        return when (val opening = FileViewing.opening(mimeType, name)) {
            // A web page would run in whatever browser or app took it, so every
            // caller sends it to the share sheet, never to [elsewhere].
            FileOpening.ShareOnly -> start(context, shareIntent(uri, mimeType, name))
            is FileOpening.InApp -> start(context, FilesBeside.put(intent(context, uri, mimeType, name, opening.kind), shown(beside, uri))) || elsewhere()
            FileOpening.OtherApp -> elsewhere()
        }
    }

    /** Those of [files] the viewer shows. One only its bytes can say is text shows when it is [opened] itself. */
    private fun shown(files: List<FileToOpen>, opened: Uri): List<ViewedFile> = files.mapNotNull { file ->
        val kind = (FileViewing.opening(file.mimeType, file.name) as? FileOpening.InApp)?.kind
        kind?.takeIf { it != ViewerKind.TEXT_IF_READABLE || file.uri == opened }?.let { ViewedFile(file.uri, file.mimeType, file.name, it) }
    }

    /** Starts [intent]; from outside a screen it needs a task of its own to start in. */
    private fun start(context: Context, intent: Intent): Boolean {
        if (context.findActivity() == null) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent) }.isSuccess
    }

    fun intent(context: Context, uri: Uri, mimeType: String, name: String, kind: ViewerKind): Intent =
        Intent(context, FileViewerActivity::class.java)
            .setDataAndType(uri, mimeType)
            .putExtra(EXTRA_NAME, name)
            .putExtra(EXTRA_KIND, kind.name)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    /** [uri] in another app, through the system's chooser, which says so itself when no app takes it. */
    fun elsewhereIntent(uri: Uri, mimeType: String, name: String): Intent =
        Intent.createChooser(
            Intent(Intent.ACTION_VIEW).setDataAndTypeAndNormalize(uri, mimeType).granting(uri, name),
            null,
        )

    /**
     * What "Open in another app" does for [uri]: the chooser, or the share sheet for a file another
     * app would run, which the viewer shows as text ([FileViewing.runsElsewhere]), by its own type
     * or by the one its name has: the app picked asks the FileProvider, which goes by the name.
     */
    fun leavingIntent(
        uri: Uri,
        mimeType: String,
        name: String,
        extensionLookup: (String) -> String? = { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) },
    ): Intent {
        val nameType = extensionLookup(name.substringAfterLast('.', missingDelimiterValue = "").lowercase()).orEmpty()
        val runs = FileViewing.runsElsewhere(mimeType, name) || FileViewing.runsElsewhere(nameType, name)
        return if (runs) shareIntent(uri, mimeType, name) else elsewhereIntent(uri, mimeType, name)
    }

    /** [uri] in the share sheet, as Share or Save does elsewhere in the app. */
    fun shareIntent(uri: Uri, mimeType: String, name: String): Intent =
        Intent.createChooser(
            Intent(Intent.ACTION_SEND).setTypeAndNormalize(mimeType).putExtra(Intent.EXTRA_STREAM, uri).granting(uri, name),
            null,
        )

    /** Read access for the app picked, carried by the clip the chooser passes on. */
    private fun Intent.granting(uri: Uri, name: String): Intent = apply {
        clipData = ClipData.newRawUri(name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
