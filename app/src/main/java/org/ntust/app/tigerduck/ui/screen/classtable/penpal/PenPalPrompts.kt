package org.ntust.app.tigerduck.ui.screen.classtable.penpal

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.penpal.PairedPenPal
import org.ntust.app.tigerduck.penpal.PenPalCodeModel
import org.ntust.app.tigerduck.penpal.PenPalPairingFailure
import org.ntust.app.tigerduck.penpal.PenPalRequestModel
import org.ntust.app.tigerduck.penpal.PenPalStudent
import org.ntust.app.tigerduck.ui.component.FieldShape
import org.ntust.app.tigerduck.ui.component.TigerDuckDialog
import org.ntust.app.tigerduck.ui.component.TigerDuckTextField

/**
 * A pairing dialog, one at a time, as iOS's `PenPalPrompt` (PenPalPrompts.swift:4-35): the
 * requester's confirmation and wait, the code owner's request, and both students' pairing and
 * failures.
 */
internal sealed interface PenPalPrompt {
    /** Whose code was read: the requester asks to pair, or leaves. */
    data class Confirm(val owner: PenPalStudent) : PenPalPrompt

    /** The requester's request stands while the code's owner, if known, answers it. */
    data class Waiting(val owner: PenPalStudent?) : PenPalPrompt

    /** Someone asked with the code shown: the owner accepts or refuses, again after a [failure] that may pass by itself. */
    data class Asked(val student: PenPalStudent, val failure: PenPalPairingFailure? = null) : PenPalPrompt

    /** A pairing made: a nickname for the pen pal, the default named in the field. */
    data class Paired(val penPal: PairedPenPal) : PenPalPrompt

    data class Failed(val failure: PenPalPairingFailure) : PenPalPrompt
}

/** What the student answered a [PenPalPrompt] with. */
internal sealed interface PenPalAnswer {
    /** The requester's confirmation: ask to pair. */
    data object Invite : PenPalAnswer

    /** The requester leaves the confirmation or the wait. */
    data object Cancel : PenPalAnswer

    data object Accept : PenPalAnswer

    data object Refuse : PenPalAnswer

    /** The nickname typed for a pen pal just paired; blank keeps the default. */
    data class Name(val nickname: String) : PenPalAnswer

    data class Dismissed(val failure: PenPalPairingFailure) : PenPalAnswer

    /** Go to settings, from [PenPalPairingFailure.NEEDS_SYNC]: TigerSync's page. */
    data object OpenSyncSettings : PenPalAnswer
}

/**
 * The dialog the code owner's [PenPalCodeModel.State] shows (iOS PenPalCodeSheet.swift:75-79): the
 * pairing, else a failure but one that may pass by itself, which the sheet shows in the code's
 * place and a request in its own dialog, else a request.
 */
internal val PenPalCodeModel.State.prompt: PenPalPrompt?
    get() {
        paired?.let { return PenPalPrompt.Paired(it) }
        failure?.takeUnless { it.mayPassByItself }?.let { return PenPalPrompt.Failed(it) }
        return asker?.let { PenPalPrompt.Asked(it, failure) }
    }

/** The dialog a requester's step shows (iOS PenPalPrompts.swift:53-62). */
internal val PenPalRequestModel.Step.prompt: PenPalPrompt
    get() = when (this) {
        is PenPalRequestModel.Step.Confirm -> PenPalPrompt.Confirm(owner)
        is PenPalRequestModel.Step.Waiting -> PenPalPrompt.Waiting(owner)
        is PenPalRequestModel.Step.Paired -> PenPalPrompt.Paired(penPal)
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
 * Whether the code sheet closes once the failure is dismissed: one a new code cannot help, as iOS
 * closes it for these (PenPalCodeSheet.swift:68). After any other, the next poll tries again.
 */
internal val PenPalPairingFailure.closesCodeSheet: Boolean
    get() = when (this) {
        PenPalPairingFailure.NEEDS_SYNC, PenPalPairingFailure.LIMIT, PenPalPairingFailure.DEMO,
        PenPalPairingFailure.FDROID, PenPalPairingFailure.SIGNED_OUT -> true
        else -> false
    }

/**
 * Shows [prompt] as a dialog, and hands each answer to [onAnswer] (iOS PenPalPrompts.swift:114-134).
 * While [busy], an answer is under way and the buttons wait for it.
 */
@Composable
internal fun PenPalPrompts(prompt: PenPalPrompt?, busy: Boolean, onAnswer: (PenPalAnswer) -> Unit) {
    // Keyed, so the next prompt starts with fresh fields; a request's failure is the same prompt's.
    key((prompt as? PenPalPrompt.Asked)?.student ?: prompt) {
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
            is PenPalPrompt.Asked -> TigerDuckDialog(
                // Answered with a button only: a stray tap outside would refuse the request.
                onDismissRequest = {},
                dismissable = false,
                title = stringResource(R.string.pen_pal_request_title),
                message = prompt.student.label,
                confirmText = stringResource(R.string.pen_pal_accept),
                onConfirm = { onAnswer(PenPalAnswer.Accept) },
                confirmEnabled = !busy,
                dismissText = stringResource(R.string.pen_pal_refuse),
                onDismiss = { onAnswer(PenPalAnswer.Refuse) },
                dismissEnabled = !busy,
                content = prompt.failure?.let { { AnswerFailure(it) } },
            )
            is PenPalPrompt.Paired -> NicknameDialog(prompt.penPal) { onAnswer(PenPalAnswer.Name(it)) }
            is PenPalPrompt.Failed -> FailureDialog(prompt.failure, onAnswer)
        }
    }
}

/** Why the answer to a request did not go through, read aloud as it shows. */
@Composable
private fun AnswerFailure(failure: PenPalPairingFailure) {
    Text(
        text = stringResource(failure.title),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.error,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/**
 * The nickname step: what is typed, or the default the field shows, names the pen pal. The field
 * takes the focus at once, as an iOS alert's does, which also shows the default in it.
 */
@Composable
private fun NicknameDialog(penPal: PairedPenPal, onDone: (String) -> Unit) {
    var draft by rememberSaveable(penPal.id) { mutableStateOf("") }
    val default = PenPalStudent.defaultNickname(penPal.student.name, penPal.student.studentId)
    val focus = remember { FocusRequester() }
    TigerDuckDialog(
        // Back keeps what was typed, as Done does: the pairing is made either way.
        onDismissRequest = { onDone(draft) },
        title = stringResource(R.string.pen_pal_added_title),
        message = stringResource(R.string.pen_pal_added_message),
        confirmText = stringResource(R.string.action_done),
        onConfirm = { onDone(draft) },
    ) {
        TigerDuckTextField(
            value = draft,
            onValueChange = { draft = it },
            label = { Text(stringResource(R.string.class_table_nickname)) },
            placeholder = { Text(default) },
            singleLine = true,
            shape = FieldShape,
            cursorAtEnd = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onDone(draft) }),
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
        // In the dialog's own window, once the field is in it.
        LaunchedEffect(focus) { focus.requestFocus() }
    }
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
private fun FailureDialog(failure: PenPalPairingFailure, onAnswer: (PenPalAnswer) -> Unit) {
    val dismissed = { onAnswer(PenPalAnswer.Dismissed(failure)) }
    val needsSync = failure == PenPalPairingFailure.NEEDS_SYNC
    TigerDuckDialog(
        onDismissRequest = dismissed,
        title = stringResource(failure.title),
        message = failure.message?.let { stringResource(it) },
        confirmText = stringResource(if (needsSync) R.string.action_go_to_settings else R.string.action_confirm),
        onConfirm = if (needsSync) ({ onAnswer(PenPalAnswer.OpenSyncSettings) }) else dismissed,
        dismissText = if (needsSync) stringResource(R.string.action_cancel) else null,
        onDismiss = dismissed,
    )
}
