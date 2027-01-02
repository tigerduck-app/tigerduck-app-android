package org.ntust.app.tigerduck.ui.screen.files

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.core.content.FileProvider
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.util.fileProviderAuthority
import java.io.File
import java.util.UUID

/**
 * Copies [text], and says [copied]; what is past the most an app may hand over goes as a file in
 * [folder], which the FileProvider serves and a paste reads the text of.
 */
internal fun copyText(
    context: Context,
    text: String,
    @StringRes copied: Int = R.string.browser_copied,
    folder: File = File(context.cacheDir, "copied_text"),
) {
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    if (clipboard == null || text.isEmpty()) return
    try {
        clipboard.setPrimaryClip(ClipData.newPlainText("text", text))
    } catch (_: RuntimeException) {
        val handedOver = runCatching {
            folder.mkdirs()
            // A name of its own each time: a paste may still be reading the last, which is kept until the next.
            folder.listFiles().orEmpty().sortedByDescending { it.lastModified() }.drop(1).forEach { it.delete() }
            val file = File(folder, "${UUID.randomUUID()}.txt")
            file.writeText(text)
            clipboard.setPrimaryClip(ClipData("text", arrayOf("text/plain"), ClipData.Item(FileProvider.getUriForFile(context, fileProviderAuthority(context), file))))
        }
        if (handedOver.isFailure) return
    }
    // Android 13 and later say so themselves.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) Toast.makeText(context, copied, Toast.LENGTH_SHORT).show()
}
