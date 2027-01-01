package org.ntust.app.tigerduck.ui.screen.classtable.penpal

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.penpal.PenPalPairingFailure
import org.ntust.app.tigerduck.penpal.PenPalRequestModel
import org.ntust.app.tigerduck.penpal.PenPalStudent
import org.ntust.app.tigerduck.ui.component.TigerDuckDialog

/**
 * A pairing dialog, one at a time, as iOS's `PenPalPrompt` (PenPalPrompts.swift): the requester's
 * confirmation and wait, and why pairing cannot go on.
 */
internal sealed interface PenPalPrompt {
    /** Whose code was read: the requester asks to pair, or leaves. */
    data class Confirm(val owner: PenPalStudent) : PenPalPrompt

    /** The requester's request stands while the code's owner, if known, answers it. */
    data class Waiting(val owner: PenPalStudent?) : PenPalPrompt

    data class Failed(val failure: PenPalPairingFailure) : PenPalPrompt
}

/** What the student answered a [PenPalPrompt] with. */
internal sealed interface PenPalAnswer {
    /** The requester's confirmation: ask to pair. */
    data object Invite : PenPalAnswer

    /** The requester leaves the confirmation or the wait. */
    data object Cancel : PenPalAnswer

    data class Dismissed(val failure: PenPalPairingFailure) : PenPalAnswer

    /** Go to settings, from [PenPalPairingFailure.NEEDS_SYNC]: TigerSync's page. */
    data object OpenSyncSettings : PenPalAnswer
}

/** The dialog a requester's step shows; none once the request ended, whose page opens then. */
internal val PenPalRequestModel.Step.prompt: PenPalPrompt?
    get() = when (this) {
        is PenPalRequestModel.Step.Confirm -> PenPalPrompt.Confirm(owner)
        is PenPalRequestModel.Step.Waiting -> PenPalPrompt.Waiting(owner)
        PenPalRequestModel.Step.Sent, PenPalRequestModel.Step.Paired -> null
        is PenPalRequestModel.Step.Failed -> PenPalPrompt.Failed(failure)
    }

/** The failure's title (iOS PenPalPrompts.swift:37-51); F-Droid's and a signed-out one's are Android's own. */
@get:StringRes
internal val PenPalPairingFailure.title: Int
    get() = when (this) {
        PenPalPairingFailure.REFUSED -> R.string.pen_pal_refused
        PenPalPairingFailure.CODE_GONE -> R.string.pen_pal_code_gone
        PenPalPairingFailure.NEEDS_SYNC -> R.string.pen_pal_needs_sync
        PenPalPairingFailure.OTHER_SYNC_OFF -> R.string.pen_pal_other_sync_off
        PenPalPairingFailure.ALREADY -> R.string.pen_pal_already
        PenPalPairingFailure.LIMIT -> R.string.pen_pal_limit
        PenPalPairingFailure.DEMO -> R.string.pen_pal_unavailable_demo
        PenPalPairingFailure.FDROID -> R.string.sync_fdroid_unavailable_title
        PenPalPairingFailure.SIGNED_OUT -> R.string.common_sign_in_required_feature
        PenPalPairingFailure.OWN_CODE -> R.string.class_table_import_failed
        PenPalPairingFailure.TOO_MANY_TRIES -> R.string.pen_pal_code_too_many
        PenPalPairingFailure.SUSPENDED -> R.string.pen_pal_suspended
        PenPalPairingFailure.BLOCKED_BY_ME -> R.string.pen_pal_blocked_by_me
        PenPalPairingFailure.REQUEST_LIMIT -> R.string.pen_pal_student_id_request_limit
        PenPalPairingFailure.REQUEST_UNAVAILABLE -> R.string.pen_pal_request_unavailable
        PenPalPairingFailure.UNAVAILABLE_IN_DEMO -> R.string.demo_account_unavailable
        PenPalPairingFailure.UNREACHABLE -> R.string.error_network_unavailable
    }

/** What the failure's dialog says below its title, if anything. */
@get:StringRes
internal val PenPalPairingFailure.message: Int?
    get() = when (this) {
        PenPalPairingFailure.OWN_CODE -> R.string.class_table_import_own_code_message
        PenPalPairingFailure.FDROID -> R.string.sync_fdroid_unavailable_body
        else -> null
    }

/**
 * Shows [prompt] as a dialog, and hands each answer to [onAnswer] (iOS PenPalPrompts.swift:114-134).
 * While [busy], an answer is under way and the buttons wait for it.
 */
@Composable
internal fun PenPalPrompts(prompt: PenPalPrompt?, busy: Boolean, onAnswer: (PenPalAnswer) -> Unit) {
    // Keyed, so the next prompt starts with fresh fields.
    key(prompt) {
        when (prompt) {
            null -> Unit
            is PenPalPrompt.Confirm -> TigerDuckDialog(
                // Answered with a button only, as iOS's alert is.
                onDismissRequest = {},
                dismissable = false,
                title = stringResource(R.string.pen_pal_add_title),
                message = prompt.owner.label,
                // iOS confirms with Accept; pen_pal_invite is unused on both.
                confirmText = stringResource(R.string.pen_pal_accept),
                onConfirm = { onAnswer(PenPalAnswer.Invite) },
                confirmEnabled = !busy,
                dismissText = stringResource(R.string.action_cancel),
                onDismiss = { onAnswer(PenPalAnswer.Cancel) },
                dismissEnabled = !busy,
            )
            is PenPalPrompt.Waiting -> TigerDuckDialog(
                // A stray tap outside would take the request back.
                onDismissRequest = {},
                dismissable = false,
                title = stringResource(R.string.pen_pal_waiting_title),
                message = prompt.owner?.label,
                dismissText = stringResource(R.string.action_cancel),
                onDismiss = { onAnswer(PenPalAnswer.Cancel) },
            )
            is PenPalPrompt.Failed -> FailedPrompt(prompt.failure, onAnswer)
        }
    }
}

/** How often a requester's wait is read while the app is in the foreground, as iOS polls it. */
internal const val POLL_MILLIS = 2_000L

/** Tells why something of the pen pal pages did not go through (iOS penPalFailure). */
@Composable
internal fun PenPalFailureDialog(failure: PenPalPairingFailure, onDismiss: () -> Unit) {
    TigerDuckDialog(
        onDismissRequest = onDismiss,
        title = stringResource(failure.title),
        message = failure.message?.let { stringResource(it) },
        confirmText = stringResource(R.string.action_got_it),
    )
}

/**
 * The dialogs of [request], a pairing code read by a scan or a link (iOS penPalRequestPrompts,
 * PenPalPrompts.swift:142-161), each answer handed to [onAnswer]. The wait is read every 2 s while
 * the app is in the foreground; going to the background stops the reads and leaves nothing.
 */
@Composable
internal fun PenPalRequestPrompts(request: PenPalRequestModel, onAnswer: (PenPalAnswer) -> Unit) {
    val step by request.step.collectAsStateWithLifecycle()
    val busy by request.isBusy.collectAsStateWithLifecycle()
    val waiting = step is PenPalRequestModel.Step.Waiting
    // By the activity's lifecycle, read here, outside the dialog's own window.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(request, waiting, lifecycle) {
        if (!waiting) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                request.poll()
                delay(POLL_MILLIS)
            }
        }
    }
    PenPalPrompts(step?.prompt, busy, onAnswer)
}

@Composable
private fun FailedPrompt(failure: PenPalPairingFailure, onAnswer: (PenPalAnswer) -> Unit) {
    val dismissed = { onAnswer(PenPalAnswer.Dismissed(failure)) }
    val needsSync = failure == PenPalPairingFailure.NEEDS_SYNC
    TigerDuckDialog(
        onDismissRequest = dismissed,
        title = stringResource(failure.title),
        message = failure.message?.let { stringResource(it) },
        confirmText = stringResource(if (needsSync) R.string.action_go_to_settings else R.string.action_got_it),
        onConfirm = if (needsSync) ({ onAnswer(PenPalAnswer.OpenSyncSettings) }) else dismissed,
        dismissText = if (needsSync) stringResource(R.string.action_cancel) else null,
        onDismiss = dismissed,
    )
}
