package org.ntust.app.tigerduck.ui.screen.penpals

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.penpal.PenPalClass
import org.ntust.app.tigerduck.penpal.PenPalClasses
import org.ntust.app.tigerduck.penpal.PenPalGate
import org.ntust.app.tigerduck.penpal.PenPalLinkModel
import org.ntust.app.tigerduck.penpal.PenPalLinkModels
import org.ntust.app.tigerduck.penpal.PenPalPairingFailure
import org.ntust.app.tigerduck.penpal.PenPalRequestStore
import org.ntust.app.tigerduck.penpal.PenPalTriggers
import org.ntust.app.tigerduck.penpal.PenPalsPageOrder
import org.ntust.app.tigerduck.penpal.PenPalsPageSyncer
import org.ntust.app.tigerduck.penpal.penPals
import org.ntust.app.tigerduck.shared.account.SignIn
import java.time.Instant
import javax.inject.Inject

/**
 * The pen pals page (iOS PenPalsView.swift): the pen pals in the page's own order, each with the
 * class they are in or have next, how many requests wait, and the ways to a new pen pal. What it
 * sends runs on [scope], so leaving the page drops none of it.
 */
@HiltViewModel
class PenPalsViewModel internal constructor(
    private val store: ImportedClassTableStore,
    private val order: PenPalsPageOrder,
    /** Sends the page's order after a change made here ([PenPalsPageSyncer.requestSync]). */
    private val syncOrder: (SignIn) -> Unit,
    /** Whether the device's own sync pauses the pen pals ([PenPalGate.ownSyncPausesPenPals]). */
    val pausesPenPals: StateFlow<Boolean>,
    private val classes: PenPalClasses,
    private val requests: PenPalRequestStore,
    /** The student's own link for a sign-in ([PenPalLinkModels.of]). */
    private val link: (SignIn) -> PenPalLinkModel,
    /** Reads the pen pals ([PenPalTriggers.read]). */
    private val read: suspend (SignIn) -> Unit,
    val signedIn: StateFlow<Boolean>,
    private val signIn: () -> SignIn,
    private val scope: CoroutineScope,
) : ViewModel() {
    @OptIn(StartsAccountWork::class)
    @Inject constructor(
        store: ImportedClassTableStore,
        order: PenPalsPageOrder,
        syncer: PenPalsPageSyncer,
        gate: PenPalGate,
        classes: PenPalClasses,
        requests: PenPalRequestStore,
        links: PenPalLinkModels,
        triggers: PenPalTriggers,
        authService: AuthService,
        sessions: AccountSessions,
        @ApplicationScope scope: CoroutineScope,
    ) : this(
        store, order, syncer::requestSync, gate.ownSyncPausesPenPals, classes, requests,
        link = { links.of(it, authService.storedStudentId) { authService.authState.value } },
        read = triggers::read,
        signedIn = authService.authState,
        signIn = { sessions.school.current },
        scope = scope,
    )

    /** The pen pals, in the page's order. */
    val penPals: StateFlow<List<ImportedPerson>> = combine(store.tables, order.stored) { tables, order -> order.penPals(tables.people) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, order.stored.value.penPals(store.tables.value.people))

    /** How many received requests wait for an answer. */
    val waiting: StateFlow<Int> = requests.state.map { it.waiting }
        .stateIn(viewModelScope, SharingStarted.Eagerly, requests.state.value.waiting)

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    private val _failure = MutableStateFlow<Failure?>(null)

    /** What did not go through, told until dismissed. */
    val failure: StateFlow<Failure?> = _failure.asStateFlow()

    private val _sent = Channel<Unit>(Channel.CONFLATED)

    /** Each request made by student ID that went, which the requests page shows. */
    val sent: Flow<Unit> = _sent.receiveAsFlow()

    sealed interface Failure {
        data class Pairing(val failure: PenPalPairingFailure) : Failure

        /** What was typed is no student ID. */
        data object NotAStudentId : Failure

        data object OwnStudentId : Failure
    }

    init {
        viewModelScope.launch { store.load() }
    }

    /** Reads the pen pals as the page comes on screen. */
    fun appear() {
        if (!signedIn.value) return
        val signIn = signIn()
        scope.launch { read(signIn) }
    }

    /** A pull. */
    fun refresh() {
        if (_refreshing.value) return
        _refreshing.value = true
        val signIn = signIn()
        viewModelScope.launch {
            try {
                read(signIn)
            } finally {
                _refreshing.value = false
            }
        }
    }

    /** The class [person] is in or has next today at [now]; none while they are paused. */
    fun classOf(person: ImportedPerson, now: Instant): PenPalClass? = classes.of(person, now)

    /** Keeps the page's pen pals in the order of [ids]. */
    fun reorder(ids: List<String>) {
        val signIn = signIn()
        if (order.set(ids, store.tables.value.people, signIn)) syncOrder(signIn)
    }

    /** Asks the student whose ID was typed, in any case. */
    fun askByStudentId(typed: String): Job? {
        val studentId = typed.trim().uppercase()
        if (!STUDENT_ID.matches(studentId)) {
            _failure.value = Failure.NotAStudentId
            return null
        }
        val signIn = signIn()
        return scope.launch(Dispatchers.Main.immediate) {
            when (val asked = requests.ask(studentId, signIn)) {
                is PenPalRequestStore.Asked.Failed -> tell(asked.failure, signIn)
                PenPalRequestStore.Asked.Sent -> if (signIn.isCurrent) _sent.trySend(Unit)
                PenPalRequestStore.Asked.Paired -> Unit
            }
        }
    }

    /** Reads the student's own link for [copy], or tells why there is none. */
    fun copyLink(copy: (String) -> Unit): Job {
        val signIn = signIn()
        val model = link(signIn)
        return viewModelScope.launch {
            model.load()
            if (!signIn.isCurrent) return@launch
            val state = model.state.value
            state.link?.let(copy) ?: state.failure?.let { tell(it, signIn) }
        }
    }

    /** Puts another link in the place of the student's own. */
    fun resetLink(): Job {
        val signIn = signIn()
        return scope.launch(Dispatchers.Main.immediate) { link(signIn).reset()?.let { tell(it, signIn) } }
    }

    private fun tell(failure: PenPalPairingFailure, signIn: SignIn) {
        if (!signIn.isCurrent) return
        _failure.value = if (failure == PenPalPairingFailure.OWN_CODE) Failure.OwnStudentId else Failure.Pairing(failure)
    }

    fun dismissFailure() {
        _failure.value = null
    }

    private companion object {
        /** NTUST's: a letter and eight digits. */
        val STUDENT_ID = Regex("[A-Z][0-9]{8}")
    }
}
