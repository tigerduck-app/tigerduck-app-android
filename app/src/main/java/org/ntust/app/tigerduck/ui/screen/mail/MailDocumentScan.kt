package org.ntust.app.tigerduck.ui.screen.mail

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.IntentSender
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.component.TigerDuckDialog
import org.ntust.app.tigerduck.ui.screen.mail.DocumentScannerException.Reason
import org.ntust.app.tigerduck.ui.screen.settings.percentLabel
import org.ntust.app.tigerduck.util.replaceIosArg
import java.io.File

/**
 * Opens [scanner] for the mail of [captures], and hands [onScanned] the PDF it made, to take at once: what is left of it
 * goes after. Null when it says it made one and none is there. A scan called off hands over nothing. Returns null where
 * there is no scanner to open: in this build, or on this phone.
 *
 * While the phone downloads the scanner, on its first use, a dialog shows how far it is. [ComposeCaptures.scanner] keeps
 * that going when the page is made anew. The scanner opens over the page alone, and only while it is still [enabled].
 */
@Composable
internal fun rememberDocumentScan(scanner: DocumentScanner?, captures: ComposeCaptures, enabled: Boolean, onScanned: (File?) -> Unit): (() -> Unit)? {
    val activity = LocalActivity.current
    if (scanner == null || activity == null) return null
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mayOpen by rememberUpdatedState(enabled)
    val opening = captures.scanner
    var offered by remember { mutableStateOf(false) }
    LaunchedEffect(scanner) { offered = withContext(Dispatchers.IO) { scanner.isOffered() } }

    fun tell(@StringRes message: Int) = Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    val page = rememberLauncherForActivityResult(StartIntentSenderForResult()) { closed ->
        val failedToOpen = closed.data?.hasExtra(StartIntentSenderForResult.EXTRA_SEND_INTENT_EXCEPTION) == true
        when {
            closed.resultCode == Activity.RESULT_OK -> onScanned(scanner.scanIn(closed.data)?.path?.let(::File))
            closed.resultCode != Activity.RESULT_CANCELED || failedToOpen -> tell(R.string.school_mail_error_generic)
        }
        captures.scannerClosed()
    }
    fun open(start: IntentSender) {
        captures.scannerOpens()
        try {
            page.launch(IntentSenderRequest.Builder(start).build())
        } catch (_: ActivityNotFoundException) {
            captures.scannerClosed()
            tell(R.string.school_mail_error_generic)
        }
    }
    LaunchedEffect(scanner, activity, opening.isOn) {
        if (!opening.isOn) return@LaunchedEffect
        try {
            val start = scanner.open(activity, opening::downloading)
            // Asked of [opening] and the mail itself: called off or on its way out they say so at once, the page only as it is next drawn.
            lifecycle.withResumed { if (opening.isOn && mayOpen && captures.mayScan) open(start) }
        } catch (e: DocumentScannerException) {
            if (e.reason == Reason.UNSUPPORTED) offered = false
            tell(if (e.reason == Reason.OFFLINE) R.string.error_network_unavailable else R.string.school_mail_error_generic)
        }
        opening.end()
    }
    opening.downloaded?.let { ScannerDownloadDialog(it, onCancel = opening::end) }
    return if (offered) opening::begin else null
}

@Composable
private fun ScannerDownloadDialog(downloaded: Float, onCancel: () -> Unit) {
    val percent = percentLabel(downloaded, LocalConfiguration.current.locales[0])
    TigerDuckDialog(
        onDismissRequest = onCancel,
        title = stringResource(R.string.school_mail_scan_document),
        message = stringResource(R.string.browser_download_progress).replaceIosArg(1, percent),
        dismissText = stringResource(R.string.action_cancel),
    ) {
        // The line above says as much to TalkBack.
        LinearProgressIndicator(progress = { downloaded }, modifier = Modifier.fillMaxWidth().clearAndSetSemantics {})
    }
}
