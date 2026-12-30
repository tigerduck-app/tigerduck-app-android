package org.ntust.app.tigerduck.ui.screen.mail

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.mail.ComposeMode
import org.ntust.app.tigerduck.ui.screen.mail.SchoolMailComposeViewModel.RecipientSlot
import org.ntust.app.tigerduck.ui.screen.mail.SchoolMailComposeViewModel.UiState

/**
 * The compose page's fields: To, then Cc and Bcc in one row until it is written in
 * ([withFocusOn]), the subject and the mail itself. [prefilled] once the form has been filled in,
 * which is when writing starts, where [startsWritingIn] says.
 */
@Composable
internal fun MailComposeFields(state: UiState, viewModel: SchoolMailComposeViewModel, enabled: Boolean, prefilled: Boolean) {
    val toFocus = remember { FocusRequester() }
    val bodyFocus = remember { FocusRequester() }
    var started by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(prefilled, enabled, state.loadError) {
        // A field turned off takes no focus, and a mail that did not load is not started yet: Retry may load it.
        if (started || !prefilled || !enabled || state.loadError != null) return@LaunchedEffect
        started = true
        when (startsWritingIn(viewModel.mode, state)) {
            WritingStart.TO -> toFocus.requestFocus()
            WritingStart.BODY -> bodyFocus.requestFocus()
            null -> Unit
        }
    }

    @Composable
    fun Recipients(slot: RecipientSlot, title: String, focusRequester: FocusRequester = remember { FocusRequester() }) =
        MailRecipientTokenField(
            title, state.recipients(slot), { viewModel.updateRecipients(slot, it) }, enabled,
            suggestions = state.suggestions(slot), onFocused = { viewModel.fieldFocused(slot) }, focusRequester = focusRequester,
            io = viewModel.io, onReadingContact = { viewModel.readingContact(slot, it) },
            // A draft is not kept without someone picked for it, as it is not without a refused file.
            onContactUnread = viewModel::stopWaitingToSave,
        )
    val cc = stringResource(R.string.school_mail_cc)
    val bcc = stringResource(R.string.school_mail_bcc)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Recipients(RecipientSlot.TO, stringResource(R.string.school_mail_to), toFocus)
        // The folded row is the Cc field itself, so the tap that opens it writes in Cc.
        Recipients(RecipientSlot.CC, if (state.showCcBcc) cc else "$cc/$bcc")
        AnimatedVisibility(state.showCcBcc || RecipientSlot.BCC in state.contactsReading) { Recipients(RecipientSlot.BCC, bcc) }
        MailSubjectField(
            stringResource(R.string.school_mail_subject), state.subject, viewModel::setSubject, enabled, onFocused = { viewModel.fieldFocused(null) },
        )
        MailBodyField(
            stringResource(R.string.school_mail_body), state.body, viewModel::setBody, enabled, onFocused = { viewModel.fieldFocused(null) },
            modifier = Modifier.focusRequester(bodyFocus),
        )
    }
}

internal enum class WritingStart { TO, BODY }

/** Where the keyboard opens: over the quote of a reply, or in To of a mail that names no one yet. Nowhere in a mail already written. */
internal fun startsWritingIn(mode: ComposeMode, state: UiState): WritingStart? = when {
    state.dirty -> null
    mode == ComposeMode.REPLY || mode == ComposeMode.REPLY_ALL -> WritingStart.BODY
    mode != ComposeMode.DRAFT && state.to.entries.isEmpty() -> WritingStart.TO
    else -> null
}
