package org.ntust.app.tigerduck.ui.screen.mail

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AccessibilityManager
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.first
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.mail.ComposeMode
import org.ntust.app.tigerduck.mail.MailError
import org.ntust.app.tigerduck.ui.component.PageScaffold
import org.ntust.app.tigerduck.ui.component.TigerDuckDialog
import org.ntust.app.tigerduck.ui.component.countedRefresh
import org.ntust.app.tigerduck.ui.navigation.AskBeforeLeaving
import org.ntust.app.tigerduck.ui.navigation.HeldMove
import org.ntust.app.tigerduck.ui.navigation.LeaveGuard
import org.ntust.app.tigerduck.ui.screen.mail.SchoolMailComposeViewModel.ComposeError
import org.ntust.app.tigerduck.util.replaceIosArg
import org.ntust.app.tigerduck.ui.launchOrSay

/**
 * How long a confirmed send is held for Undo: [SchoolMailComposeViewModel.SEND_HOLD_MS], or as
 * long as the accessibility settings give an action ("Time to take action"), so a screen reader
 * user has the time to reach Undo on the bar.
 */
internal fun sendHoldMillis(accessibility: AccessibilityManager?): Long =
    accessibility?.calculateRecommendedTimeoutMillis(
        SchoolMailComposeViewModel.SEND_HOLD_MS, containsIcons = false, containsText = true, containsControls = true,
    ) ?: SchoolMailComposeViewModel.SEND_HOLD_MS

/** Spec §6.4 — SubscriptionRuleEditorScreen's full-screen editor with Send in the top bar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SchoolMailComposeScreen(
    onDone: () -> Unit,
    /** What a bottom-bar tap or a link asks before it pops this page. */
    leaveGuard: LeaveGuard,
    viewModel: SchoolMailComposeViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var showLeave by remember { mutableStateOf(false) }
    // A tab or a link waiting on the answer to Save draft, which moves the app on once the draft
    // is saved or discarded; none when back asked, which closes this page.
    val heldMove = remember { HeldMove() }
    var showSendConfirm by remember { mutableStateOf(false) }

    val quoteHeader = stringResource(R.string.school_mail_quote_header)
    val forwardedHeader = stringResource(R.string.school_mail_forwarded_header)
    val fromLabel = stringResource(R.string.school_mail_forward_from)
    val dateLabel = stringResource(R.string.school_mail_forward_date)
    val subjectLabel = stringResource(R.string.school_mail_forward_subject)
    val toLabel = stringResource(R.string.school_mail_details_to)
    val labels = ComposePrefill.Labels(
        quoteHeader = { date, sender -> quoteHeader.replaceIosArg(1, date).replaceIosArg(2, sender) },
        forwardedHeader = forwardedHeader,
        from = { fromLabel.replaceIosArg(1, it) },
        date = { dateLabel.replaceIosArg(1, it) },
        subject = { subjectLabel.replaceIosArg(1, it) },
        to = { toLabel.replaceIosArg(1, it) },
    )
    var prefilled by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        viewModel.prefill(labels)
        viewModel.state.first { !it.loading }
        prefilled = true
    }
    LaunchedEffect(state.done) {
        if (!state.done) return@LaunchedEffect
        if (state.savedDraft) Toast.makeText(context, R.string.school_mail_saved, Toast.LENGTH_SHORT).show()
        // A missing sent copy is not told here: the list and the mail this goes back to show it
        // until it is dismissed (SentCopyNoticeBanner).
        heldMove.release(onDone)
    }
    // A save that failed, or waited for a file that was then refused, leaves the user writing, and
    // nothing they asked for before then may move the app once they later send or discard.
    LaunchedEffect(state.error, state.errorAcknowledged, state.savesOnceAttached) {
        if (state.error != null && !state.errorAcknowledged && !state.savesOnceAttached) heldMove.drop()
    }

    // A confirmed send is held a few seconds with Undo on a bar, which goes when the hold ends,
    // either way (tigerduck-app#555).
    val snackbar = remember { SnackbarHostState() }
    val sendingHold = stringResource(R.string.school_mail_sending_hold)
    val undoSend = stringResource(R.string.school_mail_undo_send)
    val sendUndone = stringResource(R.string.school_mail_send_undone)
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(state.holding) {
        if (!state.holding) return@LaunchedEffect
        // In place of what an earlier Undo said, at once rather than after it.
        snackbar.currentSnackbarData?.dismiss()
        val answer = snackbar.showSnackbar(sendingHold, actionLabel = undoSend, duration = SnackbarDuration.Indefinite)
        if (answer == SnackbarResult.ActionPerformed) { if (viewModel.undoSend()) heldMove.drop() }
    }
    LaunchedEffect(state.undone) {
        if (!state.undone) return@LaunchedEffect
        snackbar.showSnackbar(sendUndone)
        viewModel.acknowledgeUndone()
    }
    // Undo is out of reach once the screen leaves the foreground, for another app, the recent apps
    // or the screen turning off, and the app may be closed from there: the held mail goes at once.
    // Not for a dark-mode or font-size change, which rebuilds the activity with the screen still on it.
    val activity = LocalActivity.current
    LifecycleStartEffect(viewModel) {
        onStopOrDispose { if (activity?.isChangingConfigurations != true) viewModel.sendHeldNow() }
    }

    // While sending, back (and the nav-up icon, which shares this) does nothing: popping the
    // screen mid-send would clear the ViewModel and cancel the send, the original would never be
    // marked answered, a sent draft would never be discarded, and a failure would have nowhere to
    // show (spec §8.4).
    val leave = {
        when {
            // Ignored, so a tab or a link the save is for still goes once it is saved.
            state.sending -> Unit
            state.hasChanges -> { heldMove.drop(); viewModel.stopWaitingToSave(); showLeave = true }
            else -> { heldMove.drop(); onDone() }
        }
    }
    BackHandler(onBack = leave)
    // A bottom-bar tap or a link would pop this page as back does, so it asks the same: nothing
    // while sending, Save draft with text to lose. Once saved or discarded, as it slides away, it
    // asks nothing more.
    AskBeforeLeaving(leaveGuard) { move ->
        if (heldMove.ask(move, left = state.done, cannotLeave = state.sending, nothingToLose = !state.hasChanges)) {
            viewModel.stopWaitingToSave()
            showLeave = true
        }
    }

    // Off while a save waits for files too, as during the save itself: the page closes on its own once
    // they are in, over anything still being written. Going back calls the wait off.
    val fieldsEnabled = !state.sending && !state.loading && !state.savesOnceAttached

    PageScaffold(
        title = state.subject.ifBlank { stringResource(
            when (viewModel.mode) {
                ComposeMode.REPLY -> R.string.school_mail_reply
                ComposeMode.REPLY_ALL -> R.string.school_mail_reply_all
                ComposeMode.FORWARD -> R.string.school_mail_forward
                ComposeMode.NEW, ComposeMode.DRAFT -> R.string.school_mail_compose
            },
        ) },
        oneLineTitle = true,
        onBack = leave,
        actions = {
            MailAttachMenu(fieldsEnabled, viewModel.photos::newPhoto, viewModel::addPicked)
            // A pick still being described/measured off the io dispatcher shows its own
            // spinner here, distinct from the send spinner -- Send/Save must not run
            // against a form whose attachment list isn't done changing yet.
            if (state.picking) {
                Box(Modifier.padding(horizontal = 8.dp)) { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) }
            }
            if (state.sending) {
                Box(Modifier.padding(horizontal = 16.dp)) { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) }
            } else {
                TextButton(
                    onClick = { if (viewModel.requestSend()) showSendConfirm = true },
                    enabled = !state.loading && !state.picking && state.hasRecipient,
                ) {
                    Text(stringResource(R.string.school_mail_send))
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (state.loading) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            }
            state.loadError?.let { LoadErrorBanner(it, onRetry = { viewModel.retryPrefill(labels) }) }
            state.error?.let { ErrorText(it) }
            if (state.lostAttachments.isNotEmpty()) {
                // Inline only: a mail opened again for review, which nothing failed on just now.
                Text(
                    stringResource(R.string.school_mail_held_attachments_missing).replaceIosArg(1, state.lostAttachments.joinToString(", ")),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            MailComposeFields(state, viewModel, fieldsEnabled, prefilled)
            state.attachments.forEach { attachment ->
                key(attachment.id) {
                    ComposeAttachmentRow(attachment, removable = !state.sending && !state.savesOnceAttached) { viewModel.removeAttachment(attachment.id) }
                }
            }
        }
    }

    state.error?.let { error ->
        if (!state.errorAcknowledged) ComposeErrorDialog(error, onDismiss = viewModel::acknowledgeError)
    }

    // Guarded by state.sending as well as the click site: a send that started while this was up
    // (there is no such path today, but nothing about the state shape rules it out later) must not
    // leave the confirmation floating over an in-flight send.
    if (showSendConfirm && !state.sending) {
        SendConfirmDialog(
            hasSubject = state.subject.isNotBlank(),
            onSend = { showSendConfirm = false; heldMove.drop(); viewModel.send(sendHoldMillis(accessibility)) },
            onKeepEditing = { showSendConfirm = false },
        )
    }

    if (showLeave) {
        LeaveComposeDialog(
            viewModel.mode, viewModel.opensStoredDraft,
            onSave = { showLeave = false; viewModel.saveDraft() },
            onDiscardChanges = { showLeave = false; viewModel.discard() },
            onDelete = { showLeave = false; viewModel.deleteDraft() },
            onKeepEditing = { showLeave = false; heldMove.drop() },
        )
    }
}

/**
 * Launches the system Photo Picker for images and hands back what was picked. Where the platform
 * has no picker of its own, androidx falls back to the document picker for images, with no Play
 * services involved, so the F-Droid build gets the same button.
 */
@Composable
internal fun rememberPhotoPicker(onPicked: (List<Uri>) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        if (uris.isNotEmpty()) onPicked(uris)
    }
    val context = LocalContext.current
    return { launcher.launchOrSay(context, PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly), R.string.school_mail_error_generic) }
}

/** The one place that turns a [ComposeError] into display text, shared by the inline [ErrorText]
 *  and [ComposeErrorDialog] so the two can never drift apart. */
@Composable
private fun composeErrorMessage(error: ComposeError): String = when (error) {
    is ComposeError.InvalidRecipients -> stringResource(R.string.school_mail_invalid_recipients).replaceIosArg(1, error.tokens.joinToString(", "))
    ComposeError.NoRecipient -> stringResource(R.string.school_mail_no_recipient)
    ComposeError.TooLarge -> stringResource(R.string.school_mail_too_large)
    is ComposeError.SendFailed -> sendFailureLines(error.error).map { stringResource(it) }.joinToString("\n")
    is ComposeError.DraftFailed -> stringResource(error.error.messageRes())
}

/**
 * The lines a failed send shows, as string resources: that it failed and why, or, for one that
 * may have gone out ([MailError.SendUnconfirmed]), only that, as the iPhone says it in place of
 * the failure line.
 */
internal fun sendFailureLines(error: MailError): List<Int> =
    if (error is MailError.SendUnconfirmed) {
        listOf(error.messageRes())
    } else {
        listOf(R.string.school_mail_send_failed, error.messageRes())
    }

@Composable
private fun ErrorText(error: ComposeError) {
    Text(composeErrorMessage(error), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
}

/** A must-dismiss popup for [error], raised *in addition to* [ErrorText] -- never instead of it.
 *  Dismissing only flips [SchoolMailComposeViewModel.acknowledgeError]; it never clears
 *  [SchoolMailComposeViewModel.UiState.error] itself, so the inline message stays on screen. */
@Composable
private fun ComposeErrorDialog(error: ComposeError, onDismiss: () -> Unit) {
    TigerDuckDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.feature_school_mail),
        message = composeErrorMessage(error),
        confirmText = stringResource(R.string.action_got_it),
        onConfirm = onDismiss,
    )
}

/** A failed [SchoolMailComposeViewModel.prefill]/[SchoolMailComposeViewModel.retryPrefill], kept
 *  in its own state slot: this banner (and its Retry action) stays up regardless of any attachment
 *  change or send/save error happening alongside it, until a load actually succeeds. */
@Composable
private fun LoadErrorBanner(error: MailError, onRetry: () -> Unit) {
    Column {
        Text(stringResource(error.messageRes()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        TextButton(onClick = countedRefresh(onRetry), contentPadding = PaddingValues(0.dp)) {
            Text(stringResource(R.string.action_retry))
        }
    }
}
