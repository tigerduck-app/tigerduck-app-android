package org.ntust.app.tigerduck.ui.screen.settings

import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.auth.session.AccountSession
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.data.preferences.CredentialManager
import org.ntust.app.tigerduck.demo.DemoAccount
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.ui.component.TigerDuckDialog
import javax.inject.Inject

/**
 * Whether [account]'s sign-out waits for its answer. A yes signs out once, however often it is
 * tapped, and only the sign-in the question was asked under, as a course's delete does.
 *
 * [studentId] tells the library's accounts apart: its [AccountSession] moves at a sign-out alone,
 * so another account signed in over a refused one stays under the same sign-in.
 */
@OptIn(StartsAccountWork::class)
@Stable
internal class SignOutQuestion(private val account: AccountSession, private val studentId: () -> String? = { null }) {
    private class Asked(val signIn: SignIn, val studentId: String?)

    private var asked by mutableStateOf<Asked?>(null)

    val isAsked: Boolean get() = asked != null

    /** Whether a yes still means the account asked about. */
    val stands: Boolean get() = asked?.let { it.signIn.isCurrent && it.studentId == studentId() } == true

    fun ask() {
        asked = Asked(account.current, studentId())
    }

    fun dismiss() {
        asked = null
    }

    fun confirm(signOut: () -> Unit) {
        val stands = this.stands
        asked = null
        if (stands) signOut()
    }
}

/** The library's and School Mail's sign-out questions, which wait here, so a page drawn anew keeps them. */
@HiltViewModel
class SignOutQuestionsViewModel @Inject constructor(sessions: AccountSessions, credentials: CredentialManager, demo: DemoAccount) : ViewModel() {
    internal val library = SignOutQuestion(sessions.library) { demo.libraryUsername ?: credentials.libraryUsername }
    internal val mail = SignOutQuestion(sessions.mail)
}

/**
 * [question] while it is asked, under [title]. An account that leaves meanwhile, [signedIn] false or
 * another in its place, takes its question along.
 */
@Composable
internal fun SignOutQuestionDialog(question: SignOutQuestion, title: String, signedIn: Boolean, onSignOut: () -> Unit) {
    if (!question.isAsked) return
    if (!signedIn || !question.stands) {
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
