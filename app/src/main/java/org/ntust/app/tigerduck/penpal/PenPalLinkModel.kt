package org.ntust.app.tigerduck.penpal

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.ntust.app.tigerduck.demo.DemoPenPals
import org.ntust.app.tigerduck.shared.account.SignIn
import javax.inject.Inject

/**
 * The student's own pairing link as a page shows it (iOS PenPalLinkModel.swift), under one sign-in.
 * The last one read ([PenPalLinkStore]) shows at once, and with no connection too. The demo's is a
 * link the backend never issues.
 */
class PenPalLinkModel internal constructor(
    private val signIn: SignIn,
    /** Whose link it is, known before it is read. */
    studentId: String?,
    private val store: PenPalLinkStore,
    /** Whether a sign-in is the demo account's ([DemoPenPals.covers]). */
    private val covers: (SignIn) -> Boolean,
    /** Why a sign-in cannot pair now ([PenPalGate.blocked]), or null when it may try. */
    private val blocked: (SignIn) -> PenPalPairingFailure?,
) {
    /** The link and its owner, or why there is no link to show; a link shown stands over a read that failed. */
    data class State(val link: String? = null, val owner: PenPalStudent? = null, val failure: PenPalPairingFailure? = null) {
        // Whoever has the link may ask to pair: never in a log line.
        override fun toString(): String = "State(failure=$failure)"
    }

    private val covered = covers(signIn)
    private val _state = MutableStateFlow(
        State(owner = studentId?.let { PenPalStudent(it, null) }).let { if (mayPairNow) it.with(store.own.value) else it },
    )
    val state: StateFlow<State> = _state.asStateFlow()

    private fun State.with(own: OwnPenPalLink?): State = if (own == null) this else State(own.link, own.student)

    /** Whether the link can be shown now: a wait for TigerSync to be turned on ends with this. */
    val mayPairNow: Boolean get() = covered || blocked(signIn) == null

    /** Whether the sign-in it was made for stands: what an answer may be told under. */
    val isCurrent: Boolean get() = signIn.isCurrent

    /** Reads the link. A failure the connection is to blame for leaves the last link shown. */
    suspend fun load() {
        if (covered) {
            val owner = _state.value.owner ?: return
            _state.value = _state.value.with(store.own.value ?: OwnPenPalLink(PenPalLink.DEMO, owner))
            return
        }
        blocked(signIn)?.let { return fail(it) }
        val failure = store.read(signIn)
        if (!signIn.isCurrent) return
        // The one kept, not the one shown: a reset the read waited for may have put another in its place.
        if (failure == null || failure == PenPalPairingFailure.UNREACHABLE && store.own.value != null) {
            _state.value = _state.value.with(store.own.value)
        } else {
            fail(failure)
        }
    }

    /** Puts another link in this one's place; answers why it could not, or null. */
    suspend fun reset(): PenPalPairingFailure? {
        if (covered) return PenPalPairingFailure.UNAVAILABLE_IN_DEMO
        blocked(signIn)?.let { return it }
        return store.reset(signIn)
    }

    private fun fail(failure: PenPalPairingFailure) {
        _state.value = State(owner = _state.value.owner, failure = failure)
    }
}

/** Makes the [PenPalLinkModel] of a sign-in. */
class PenPalLinkModels @Inject constructor(
    private val store: PenPalLinkStore,
    private val gate: PenPalGate,
    private val demo: DemoPenPals,
) {
    /** [signedIn] says whether anyone is signed in to the school account now. */
    fun of(signIn: SignIn, studentId: String?, signedIn: () -> Boolean): PenPalLinkModel =
        PenPalLinkModel(signIn, studentId, store, demo::covers) { gate.blocked(it, signedIn()) }
}
