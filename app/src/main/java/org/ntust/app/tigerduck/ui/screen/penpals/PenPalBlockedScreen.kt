package org.ntust.app.tigerduck.ui.screen.penpals

import android.util.Log
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.penpal.PenPalBlock
import org.ntust.app.tigerduck.penpal.PenPalBlocks
import org.ntust.app.tigerduck.penpal.PenPalPairingFailure
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.ui.component.ContentCard
import org.ntust.app.tigerduck.ui.component.EmptyStateView
import org.ntust.app.tigerduck.ui.component.PageScaffold
import org.ntust.app.tigerduck.ui.component.countedRefresh
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.PenPalFailureDialog
import org.ntust.app.tigerduck.util.logSummary
import javax.inject.Inject

/** The students this one has blocked, read as the page comes on screen and kept nowhere (iOS PenPalBlocks.swift). */
@HiltViewModel
class PenPalBlockedViewModel internal constructor(
    private val blocks: PenPalBlocks,
    val signedIn: StateFlow<Boolean>,
    private val signIn: SignIn,
    private val scope: CoroutineScope,
) : ViewModel() {
    @OptIn(StartsAccountWork::class)
    @Inject constructor(
        blocks: PenPalBlocks,
        authService: AuthService,
        sessions: AccountSessions,
        @ApplicationScope scope: CoroutineScope,
    ) : this(blocks, authService.authState, sessions.school.current, scope)

    data class State(
        /** Null until read. */
        val blocks: List<PenPalBlock>? = null,
        /** Whether the last read failed. */
        val hasFailed: Boolean = false,
        /** The students on their way off the list. */
        val unblocking: Set<String> = emptySet(),
        /** An unblock that did not go through, told until dismissed. */
        val failure: PenPalPairingFailure? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    fun load(): Job = viewModelScope.launch {
        _state.update { it.copy(hasFailed = false) }
        try {
            val read = blocks.read(signIn)
            if (signIn.isCurrent) _state.update { it.copy(blocks = read, hasFailed = false) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "blocked students not read: ${e.logSummary()}")
            _state.update { it.copy(hasFailed = true) }
        }
    }

    /** Takes [block] off the list; null, with nothing sent, while it is on its way. */
    fun unblock(block: PenPalBlock): Job? {
        if (block.studentId in _state.value.unblocking) return null
        _state.update { it.copy(unblocking = it.unblocking + block.studentId) }
        return scope.launch(Dispatchers.Main.immediate) {
            try {
                blocks.unblock(block.studentId, signIn)
                _state.update { now -> now.copy(blocks = now.blocks?.filter { it.studentId != block.studentId }) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (signIn.isCurrent) _state.update { it.copy(failure = PenPalPairingFailure.of(e)) }
            } finally {
                _state.update { it.copy(unblocking = it.unblocking - block.studentId) }
            }
        }
    }

    fun dismissFailure() = _state.update { it.copy(failure = null) }

    private companion object {
        const val TAG = "PenPalBlocked"
    }
}

/** The page of the blocked students, each with Unblock (iOS PenPalBlockedView.swift). */
@Composable
fun PenPalBlockedScreen(
    onBack: () -> Unit,
    viewModel: PenPalBlockedViewModel = hiltViewModel(),
    pictures: PenPalListPicturesViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LifecycleStartEffect(viewModel) {
        val _ = viewModel.load()
        onStopOrDispose {}
    }
    ClosesAtSignOut(viewModel.signedIn, onBack)
    PageScaffold(title = stringResource(R.string.pen_pal_blocked_title), onBack = onBack) { padding ->
        PenPalBlockedList(
            state, pictures,
            onUnblock = { val _ = viewModel.unblock(it) }, onRetry = { val _ = viewModel.load() }, modifier = Modifier.padding(padding),
        )
    }
    state.failure?.let { PenPalFailureDialog(it, viewModel::dismissFailure) }
}

@Composable
internal fun PenPalBlockedList(
    state: PenPalBlockedViewModel.State,
    pictures: PenPalListPicturesViewModel,
    onUnblock: (PenPalBlock) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val blocks = state.blocks
    if (blocks.isNullOrEmpty()) {
        InPageMiddle(modifier) {
            when {
                blocks != null -> EmptyStateView(Icons.Filled.Block, stringResource(R.string.pen_pal_blocked_empty), message = null)
                state.hasFailed -> EmptyStateView(
                    Icons.Filled.CloudOff, stringResource(R.string.error_network_unavailable), message = null,
                    actionLabel = stringResource(R.string.action_retry), onAction = countedRefresh(onRetry),
                )
                else -> CircularProgressIndicator()
            }
        }
        return
    }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = 32.dp)) {
        items(blocks, key = { it.studentId }) { block ->
            ContentCard {
                StudentRow(block.studentId, block.name, detail = block.name?.let { block.studentId }, modifier = Modifier.padding(16.dp), pictures = pictures) {
                    RowButton(R.string.pen_pal_unblock, enabled = block.studentId !in state.unblocking) { onUnblock(block) }
                }
            }
        }
    }
}
