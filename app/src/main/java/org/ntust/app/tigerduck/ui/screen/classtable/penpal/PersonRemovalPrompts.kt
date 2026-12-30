package org.ntust.app.tigerduck.ui.screen.classtable.penpal

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.network.NetworkChecker
import org.ntust.app.tigerduck.penpal.PenPalChanges
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.PenPalSwitchesViewModel.Failure
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ImportedPersonDeleteDialog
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
    private val _failure = MutableStateFlow<Failure?>(null)

    /** An end that did not go through, told until dismissed. */
    val failure: StateFlow<Failure?> = _failure.asStateFlow()

    /** Ends the pairing with the pen pal [id]; null, with nothing sent, while theirs is out already. */
    fun end(id: String): Job? {
        if (!ending.add(id)) return null
        val signIn = signIn()
        return scope.launch(Dispatchers.Main.immediate) {
            try {
                changes.end(id, signIn)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _failure.value = penPalFailure(e, Failure.END, hasNetwork)
            } finally {
                ending -= id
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
        PenPalEndDialog(asking.nickname, onEnd = { val _ = viewModel.end(asking.id); onDone() }, onDismiss = onDone)
    } else if (asking != null) {
        ImportedPersonDeleteDialog(asking, onDelete = { onDelete(asking); onDone() }, onDismiss = onDone)
    }
    failure?.let { PenPalFailedDialog(it, onDismiss = viewModel::dismissFailed) }
}
