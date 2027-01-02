package org.ntust.app.tigerduck.ui.screen.mail

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.mail.model.MailRow
import org.ntust.app.tigerduck.mail.model.MailSummary
import org.ntust.app.tigerduck.ui.component.EmptyStateView
import org.ntust.app.tigerduck.ui.component.countedRefresh

/** [row]'s mail over its card's menu, read as [MailPeekViewModel.read] says while it is shown. */
@Composable
internal fun MailRowPreview(row: MailRow, onOpen: () -> Unit, viewModel: MailPeekViewModel = hiltViewModel()) {
    val theme = rememberMailTheme()
    var attempt by remember { mutableIntStateOf(0) }
    val peek by produceState<MailPeek>(MailPeek.Loading, row.key, theme, attempt) {
        value = MailPeek.Loading
        value = viewModel.read(row, theme)
    }
    val self by produceState<String?>(null) { value = viewModel.ownAddress() }
    val textZoom by viewModel.textSize.flow.collectAsStateWithLifecycle()
    MailPeekPage(row.summary, peek, theme, viewModel.mailDomain, self, textZoom, onOpen, onRetry = { attempt++ })
}

/**
 * The mail as its own page draws it, its header, its warnings and its text, to be looked at alone:
 * it scrolls, and a tap anywhere on it opens the mail, but on a Retry, which takes its own.
 */
@Composable
internal fun MailPeekPage(
    summary: MailSummary,
    peek: MailPeek,
    theme: MailHtmlTheme,
    mailDomain: String,
    selfAddress: String?,
    textZoom: Int,
    onOpen: () -> Unit,
    onRetry: () -> Unit,
) {
    val latestOnOpen by rememberUpdatedState(onOpen)
    val openLabel = stringResource(R.string.school_mail_open)
    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { latestOnOpen() } }.verticalScroll(rememberScrollState())) {
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            // For TalkBack, whose tap the card does not get.
            Box(Modifier.semantics(mergeDescendants = true) { onClick(openLabel) { latestOnOpen(); true } }) {
                MessageHeader(summary, mailDomain, selfAddress)
            }
            when (peek) {
                MailPeek.Loading -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).padding(24.dp))
                MailPeek.Unreadable -> WarningCard(stringResource(R.string.school_mail_load_failed_title), null)
                is MailPeek.Failed -> EmptyStateView(
                    icon = Icons.Filled.WarningAmber,
                    title = stringResource(R.string.school_mail_load_failed_title),
                    message = stringResource(peek.error.messageRes()),
                    actionLabel = stringResource(R.string.action_retry),
                    onAction = countedRefresh(onRetry),
                )
                is MailPeek.Shown -> MailText(peek.mail, theme, textZoom)
            }
        }
    }
}

@Composable
private fun MailText(mail: RenderedMail, theme: MailHtmlTheme, textZoom: Int) {
    val content = mail.content
    content.warnings.forEach { WarningCard(warningTitle(it), null) }
    val document = content.document
    if (document != null) {
        val webViewGone = rememberSaveable { mutableStateOf(false) }
        Box(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            MailWebView(
                document = document.html,
                allowedRemoteUrls = emptySet(),
                linkCount = 0,
                backgroundColor = (if (mail.page == theme) MaterialTheme.colorScheme.surface else MailHtmlTheme.LIGHT_PAPER).toArgb(),
                onLink = {},
                modifier = Modifier.fillMaxWidth(),
                textZoom = textZoom,
                unavailable = webViewGone,
            )
            // Over the WebView, which would keep the card's taps and drags for itself; not over the
            // Retry that stands in for one that is gone.
            if (!webViewGone.value) Box(Modifier.matchParentSize().pointerInput(Unit) { })
        }
    } else {
        LinkedPlainText(content.plain, content.plainLinks, onLink = {}, modifier = Modifier.fillMaxWidth().padding(16.dp), textZoom = textZoom)
    }
}
