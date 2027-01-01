package org.ntust.app.tigerduck.ui.screen.penpals

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.network.NetworkChecker
import org.ntust.app.tigerduck.penpal.PenPalChanges
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.ui.component.TigerDuckDialog
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ImportedPersonDeleteDialog
import org.ntust.app.tigerduck.util.replaceIosArg
import javax.inject.Inject

/**
 * The end of a pairing from the class table's ⋮ and the lists (iOS ShownPersonModel.endPenPalInAlert), once for
 * each pen pal, on [scope], so leaving the page drops none; [PenPalChanges] sends them in turn. The list lets the pen pal go once the backend
 * did, and the page shows the student's own class table again.
 */
@HiltViewModel
class PenPalEndViewModel internal constructor(
    private val changes: PenPalChanges,
    /** The sign-in an end is made under, read as it is made. */
    private val signIn: () -> SignIn,
    /** Whether the device has a network ([NetworkChecker.isAvailable]), read as an end fails. */
    private val hasNetwork: () -> Boolean,
    private val scope: CoroutineScope,
) : ViewModel() {
    @OptIn(StartsAccountWork::class)
    @Inject constructor(
        changes: PenPalChanges,
        sessions: AccountSessions,
        network: NetworkChecker,
        @ApplicationScope scope: CoroutineScope,
    ) : this(changes, { sessions.school.current }, network::isAvailable, scope)

    private val ending = mutableSetOf<String>()
    private val _failure = MutableStateFlow<PenPalChangeFailure?>(null)

    /** An end that did not go through, told until dismissed. */
    val failure: StateFlow<PenPalChangeFailure?> = _failure.asStateFlow()

    /** Ends the pairing with [person], [blocking] them too; null, with nothing sent, while theirs is out already. */
    fun end(person: ImportedPerson, blocking: Boolean): Job? {
        if (!ending.add(person.id)) return null
        val signIn = signIn()
        return scope.launch(Dispatchers.Main.immediate) {
            try {
                changes.end(person, blocking, signIn)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _failure.value = PenPalChangeFailure.of(e, PenPalChangeFailure.END, hasNetwork)
            } finally {
                ending -= person.id
            }
        }
    }

    fun dismissFailed() {
        _failure.value = null
    }
}

/**
 * Asks before [asking], null for no question, leaves the class tables: a pen pal by the end of the
 * pairing, anyone else by [onDelete]. Tells an end that did not go through.
 */
@Composable
internal fun PersonRemovalPrompts(
    asking: ImportedPerson?,
    onDelete: (ImportedPerson) -> Unit,
    onDone: () -> Unit,
    viewModel: PenPalEndViewModel = hiltViewModel(),
) {
    val failure by viewModel.failure.collectAsStateWithLifecycle()
    if (asking?.penPal != null) {
        PenPalEndDialog(asking.nickname, onEnd = { blocking -> val _ = viewModel.end(asking, blocking); onDone() }, onDismiss = onDone)
    } else if (asking != null) {
        ImportedPersonDeleteDialog(asking, onDelete = { onDelete(asking); onDone() }, onDismiss = onDone)
    }
    failure?.let { PenPalChangeFailedDialog(it, onDismiss = viewModel::dismissFailed) }
}

/**
 * Asks before the pairing with [nickname] ends, or ends and blocks them, which [onEnd] is told
 * (iOS ClassTablePersonDialogs).
 */
@Composable
internal fun PenPalEndDialog(nickname: String, onEnd: (blocking: Boolean) -> Unit, onDismiss: () -> Unit) {
    TigerDuckDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.pen_pal_end_confirm).replaceIosArg(1, nickname),
        message = stringResource(R.string.pen_pal_end_message),
        dismissText = stringResource(R.string.action_cancel),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onEnd(false) }, colors = errorButtonColors(), modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.action_remove))
            }
            Button(onClick = { onEnd(true) }, colors = errorButtonColors(), modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.pen_pal_end_and_block), textAlign = TextAlign.Center)
            }
        }
    }
}
