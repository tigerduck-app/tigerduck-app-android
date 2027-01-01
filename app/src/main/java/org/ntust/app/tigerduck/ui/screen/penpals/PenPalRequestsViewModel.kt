package org.ntust.app.tigerduck.ui.screen.penpals

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.penpal.PenPalPairingFailure
import org.ntust.app.tigerduck.penpal.PenPalRequestLists
import org.ntust.app.tigerduck.penpal.PenPalRequestStore
import org.ntust.app.tigerduck.shared.account.SignIn
import javax.inject.Inject

/**
 * The requests page (iOS PenPalRequestsView.swift). Answers go under the sign-in the page opened
 * with, on [scope], so leaving the page drops none.
 */
@HiltViewModel
class PenPalRequestsViewModel internal constructor(
    private val store: PenPalRequestStore,
    val signedIn: StateFlow<Boolean>,
    private val signIn: SignIn,
    private val scope: CoroutineScope,
) : ViewModel() {
    @OptIn(StartsAccountWork::class)
    @Inject constructor(
        store: PenPalRequestStore,
        authService: AuthService,
        sessions: AccountSessions,
        @ApplicationScope scope: CoroutineScope,
    ) : this(store, authService.authState, sessions.school.current, scope)

    val state: StateFlow<PenPalRequestStore.State> = store.state

    private val _unread = MutableStateFlow<PenPalPairingFailure?>(null)

    /** Why there is nothing to show, once a read has failed. */
    val unread: StateFlow<PenPalPairingFailure?> = _unread.asStateFlow()

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    private val _failure = MutableStateFlow<PenPalPairingFailure?>(null)

    /** An answer that did not go through, told until dismissed. */
    val failure: StateFlow<PenPalPairingFailure?> = _failure.asStateFlow()

    /** Reads the requests, as the page comes on screen. */
    fun load(): Job = viewModelScope.launch {
        store.load(signIn)
        _unread.value = if (store.state.value.requests == null) store.whyUnread(signIn) else null
    }

    /** A pull. */
    fun refresh() {
        if (_refreshing.value) return
        _refreshing.value = true
        viewModelScope.launch {
            try {
                load().join()
            } finally {
                _refreshing.value = false
            }
        }
    }

    fun accept(request: PenPalRequestLists.Received) = act { store.accept(request, signIn) }

    /** Refuses a request, or clears a withdrawn one. */
    fun refuse(request: PenPalRequestLists.Received, blocking: Boolean) = act { store.refuse(request, blocking, signIn) }

    fun withdraw(request: PenPalRequestLists.Sent) = act { store.withdraw(request, signIn) }

    private fun act(change: suspend () -> PenPalPairingFailure?): Job =
        scope.launch(Dispatchers.Main.immediate) { change()?.let { _failure.value = it } }

    fun dismissFailure() {
        _failure.value = null
    }
}
