package org.ntust.app.tigerduck.ui.component

import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import org.ntust.app.tigerduck.R

/** Whether an account's sign-out waits for its answer. A yes signs out once, however often it is tapped. */
@Stable
internal class SignOutQuestion(asked: Boolean = false) {
    var isAsked by mutableStateOf(asked)
        private set

    fun ask() {
        isAsked = true
    }

    fun dismiss() {
        isAsked = false
    }

    fun confirm(signOut: () -> Unit) {
        if (!isAsked) return
        isAsked = false
        signOut()
    }

    companion object {
        val Saver = Saver<SignOutQuestion, Boolean>(save = { it.isAsked }, restore = { SignOutQuestion(it) })
    }
}

@Composable
internal fun rememberSignOutQuestion(): SignOutQuestion = rememberSaveable(saver = SignOutQuestion.Saver) { SignOutQuestion() }

/**
 * [question] while it is asked, under [title]. An account that leaves meanwhile ([signedIn] false)
 * takes its question along, so a yes never signs out one that came after it.
 */
@Composable
internal fun SignOutQuestionDialog(question: SignOutQuestion, title: String, signedIn: Boolean, onSignOut: () -> Unit) {
    if (!question.isAsked) return
    if (!signedIn) {
        LaunchedEffect(question) { question.dismiss() }
        return
    }
    SignOutDialog(title = title, onSignOut = { question.confirm(onSignOut) }, onDismiss = question::dismiss)
}

/** The one question before a sign-out, the school's with what it would lose as its [message]. */
@Composable
internal fun SignOutDialog(title: String, onSignOut: () -> Unit, onDismiss: () -> Unit, message: String? = null) {
    TigerDuckDialog(
        onDismissRequest = onDismiss,
        title = title,
        message = message,
        confirmText = stringResource(R.string.action_sign_out),
        confirmColors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError,
        ),
        onConfirm = onSignOut,
        dismissText = stringResource(R.string.action_cancel),
    )
}
