package org.ntust.app.tigerduck.penpal

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.util.logSummary
import javax.inject.Inject

/**
 * The student who scanned a pairing code or opened its link (iOS PenPalRequest, PenPalPairing.swift:
 * PenPalPairing.swift). [opened] reads whose the code is without asking ([Step.Confirm]), and
 * [invite] asks. A student's link leaves a request behind, and nobody waits at its other end:
 * [Step.Sent], or [Step.Paired] when its owner had asked too. A one-time code, as released apps
 * still show, has its owner there: [Step.Waiting] stands while they answer on their phone, which
 * the host reads with [poll] every 2 s while the app is in the foreground, then [Step.Paired].
 * [Step.Failed] says why not. [cancel] leaves at any step, and takes back a request that is
 * waiting; going to the background is no leaving.
 *
 * Every request goes under the sign-in the code was [opened] under. An answer that lands after the
 * student left, or once that sign-in has ended, changes nothing. Whoever has the code may ask with
 * it: nothing here logs it.
 */
class PenPalRequestModel internal constructor(
    private val backend: PenPalBackend,
    /** Why a sign-in cannot pair now ([PenPalGate.blocked]), or null when it may try. */
    private val blocked: (SignIn) -> PenPalPairingFailure?,
    /** Reads the pen pal list once a pairing is made ([PenPalRefresh.refresh]). */
    private val refresh: suspend (SignIn) -> Unit,
    /** Where a withdrawal and the read after a pairing run, past the dialogs' own life. */
    private val scope: CoroutineScope,
) {
    constructor(
        backend: PenPalBackend,
        gate: PenPalGate,
        refresh: PenPalRefresh,
        scope: CoroutineScope,
        /** Whether anyone is signed in to the school account now. */
        signedIn: () -> Boolean,
    ) : this(backend, { gate.blocked(it, signedIn()) }, refresh::refresh, scope)

    /** Where the request stands: the dialog it shows. */
    sealed interface Step {
        /** Whose the code is, read without asking: the student confirms before the request goes. */
        data class Confirm(val owner: PenPalStudent) : Step

        /**
         * Asked with a one-time code: its owner accepts or refuses on their phone. [owner] is null for a request
         * this student had made before the code was read here, which the backend names no one for.
         */
        data class Waiting(val owner: PenPalStudent?) : Step

        /** Asked with a link: the request stands, and needs no wait. */
        data object Sent : Step

        data object Paired : Step

        data class Failed(val failure: PenPalPairingFailure) : Step
    }

    /** The code read, and the sign-in it was read under. */
    private class Asked(val code: String, val signIn: SignIn) {
        /** Whether the code is a student's link, as the look said. */
        @Volatile var isLink = false

        // Whoever has the code may ask with it: never in a log line.
        override fun toString(): String = "Asked"
    }

    // Guards what follows: the dialogs answer on the main thread while a request lands on another.
    private val lock = Any()
    private val _step = MutableStateFlow<Step?>(null)
    private val _isBusy = MutableStateFlow(false)
    private var asked: Asked? = null

    // Counts the times the student left, so the answer to a request sent before one is dropped.
    private var departures = 0

    val step: StateFlow<Step?> = _step.asStateFlow()

    /** While a look or an ask is under way: the dialog's buttons wait for it. */
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    /** Nothing shown and nothing under way: no code read, or the student left it. */
    val isIdle: Boolean get() = synchronized(lock) { idleLocked() }

    private fun idleLocked(): Boolean = _step.value == null && !_isBusy.value

    /**
     * Whether [code] is the one this request is busy with, short of a failure: read again, as the
     * same link opened twice, it is the same request, which a new one would take back.
     */
    fun reads(code: String): Boolean = synchronized(lock) { asked?.code == code && _step.value !is Step.Failed }

    /**
     * Reads [code], from a scan or a link, under [signIn]: whose it is, or why pairing cannot go
     * on, said at once without a request when this device cannot pair. Nothing unless idle and
     * [signIn] stands.
     */
    suspend fun opened(code: String, signIn: SignIn) {
        val asked = Asked(code, signIn)
        val departed = synchronized(lock) {
            if (!idleLocked() || !signIn.isCurrent) return
            this.asked = asked
            blocked(signIn)?.let { failure ->
                _step.value = Step.Failed(failure)
                return
            }
            _isBusy.value = true
            departures
        }
        answer(asked, departed, owner = null, asking = false) { backend.look(code, signIn).also { asked.isLink = it.persistent } }
    }

    /** Asks to pair, from the confirmation; once, while nothing else is under way. */
    suspend fun invite() {
        lateinit var asked: Asked
        lateinit var owner: PenPalStudent
        val departed = synchronized(lock) {
            owner = (_step.value as? Step.Confirm)?.owner ?: return
            asked = this.asked ?: return
            if (_isBusy.value) return
            _isBusy.value = true
            departures
        }
        answer(asked, departed, owner, asking = true) { ask(asked) }
    }

    /**
     * Asks with [asked]'s code. Asking by a link answers the same whether it paired the two or not,
     * so it is looked at again. The request is sent either way, so a look that fails takes nothing back.
     */
    private suspend fun ask(asked: Asked): PenPalCodeState {
        val answer = backend.ask(asked.code, asked.signIn)
        if (!answer.persistent) return answer
        return try {
            backend.look(asked.code, asked.signIn)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "pen pal request not read back: ${e.logSummary()}")
            answer
        }
    }

    /**
     * Shows the answer to [request], sent for [asked] once [departed] departures had happened,
     * unless the student left since. [owner] is the student the confirmation named, which the wait
     * goes on naming. A sign-in ended meanwhile leaves.
     *
     * An ask with a one-time code the student left while it was under way, by a newer code or link, may stand on the
     * backend all the same, where the other student could accept it unseen: it is taken back once
     * it has landed, as leaving the wait takes one back. iOS leaves it to lapse.
     */
    private suspend fun answer(
        asked: Asked,
        departed: Int,
        owner: PenPalStudent?,
        asking: Boolean,
        request: suspend () -> PenPalCodeState,
    ) {
        val answer = try {
            Result.success(request())
        } catch (e: CancellationException) {
            synchronized(lock) { if (departed == departures) _isBusy.value = false }
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        val paired = synchronized(lock) {
            if (departed != departures) {
                if (asking && !asked.isLink && asked.signIn.isCurrent) withdraw(asked)
                return
            }
            _isBusy.value = false
            // Ended: nothing to take back, as no request of its goes.
            if (!asked.signIn.isCurrent) {
                leaveLocked()
                return
            }
            answer.fold(
                onSuccess = { if (it.persistent && !asking) showLinkLocked(it) else showLocked(it, owner) },
                onFailure = {
                    _step.value = Step.Failed(PenPalPairingFailure.of(it))
                    false
                },
            )
        }
        if (paired) scope.launch { refresh(asked.signIn) }
    }

    /**
     * Reads the request while it waits. A refusal says why; no answer keeps the wait, as the
     * backend ends a request it has not been asked about for 10 s, and the next read says so.
     */
    suspend fun poll() {
        lateinit var asked: Asked
        var owner: PenPalStudent? = null
        val departed = synchronized(lock) {
            owner = (_step.value as? Step.Waiting ?: return).owner
            asked = this.asked ?: return
            if (!asked.signIn.isCurrent) {
                leaveLocked()
                return
            }
            departures
        }
        val state = try {
            backend.look(asked.code, asked.signIn)
        } catch (e: CancellationException) {
            throw e
        } catch (e: PenPalRefusedException) {
            synchronized(lock) { if (departed == departures) _step.value = Step.Failed(PenPalPairingFailure.of(e)) }
            return
        } catch (e: Exception) {
            Log.w(TAG, "pairing request read failed: ${e.logSummary()}")
            return
        }
        val paired = synchronized(lock) {
            if (departed != departures || !asked.signIn.isCurrent) return
            showLocked(state, owner)
        }
        if (paired) scope.launch { refresh(asked.signIn) }
    }

    /**
     * Leaves the request at any step: a request that is waiting is taken back, so the other student
     * cannot accept it unseen. An answer under way is dropped as it lands.
     */
    fun cancel() {
        synchronized(lock) { leaveLocked() }?.let(::withdraw)
    }

    /** Leaves, under the lock; returns the request to take back, a waiting one of a sign-in that stands. */
    private fun leaveLocked(): Asked? {
        val waiting = asked?.takeIf { _step.value is Step.Waiting && it.signIn.isCurrent }
        departures++
        _isBusy.value = false
        _step.value = null
        asked = null
        return waiting
    }

    /**
     * The step a look at a link shows: its owner each time, also over a request that stands, as
     * asking again tells them again. Never a pairing made here. Under the lock.
     */
    private fun showLinkLocked(state: PenPalCodeState): Boolean {
        _step.value = when (state.status) {
            PenPalCodeState.Status.WAITING, PenPalCodeState.Status.ASKED -> state.student?.let(Step::Confirm)
            PenPalCodeState.Status.PAIRED -> Step.Failed(PenPalPairingFailure.ALREADY)
            PenPalCodeState.Status.GONE, PenPalCodeState.Status.REFUSED -> null
        } ?: Step.Failed(PenPalPairingFailure.CODE_GONE)
        return false
    }

    /** The step [state] shows (iOS PenPalRequest.show); true when it paired. Under the lock. */
    private fun showLocked(state: PenPalCodeState, owner: PenPalStudent?): Boolean {
        val gone = Step.Failed(PenPalPairingFailure.CODE_GONE)
        val step = when (state.status) {
            PenPalCodeState.Status.WAITING -> state.student?.let(Step::Confirm) ?: gone
            // To the student who asked, the backend names no one: a request this student had made
            // before, as on another of their phones, is waited on all the same, since the read
            // keeps it standing for the owner to accept (iOS says the code is gone).
            PenPalCodeState.Status.ASKED -> if (state.persistent) Step.Sent else Step.Waiting(owner ?: state.student)
            // A pairing that has ended since names no pen pal.
            PenPalCodeState.Status.PAIRED -> if (state.penPal != null) Step.Paired else gone
            PenPalCodeState.Status.REFUSED -> Step.Failed(PenPalPairingFailure.REFUSED)
            PenPalCodeState.Status.GONE -> gone
        }
        _step.value = step
        return step == Step.Paired
    }

    private fun withdraw(asked: Asked) {
        scope.launch {
            try {
                backend.withdraw(asked.code, asked.signIn)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The backend ends a request it has not been asked about for 10 s.
                Log.w(TAG, "pairing request not withdrawn: ${e.logSummary()}")
            }
        }
    }

    private companion object {
        const val TAG = "PenPalRequest"
    }
}

/**
 * The requests a pairing code read starts, each with the app's backend, gate and read loop, and
 * [scope], the application's, where their answers run past the screen that asked.
 */
class PenPalRequests internal constructor(
    private val make: (signedIn: () -> Boolean) -> PenPalRequestModel,
    val scope: CoroutineScope,
) {
    @Inject constructor(
        backend: PenPalBackend,
        gate: PenPalGate,
        refresh: PenPalRefresh,
        @ApplicationScope scope: CoroutineScope,
    ) : this({ signedIn -> PenPalRequestModel(backend, gate, refresh, scope, signedIn) }, scope)

    /** A request; [signedIn] says whether anyone is signed in to the school account now. */
    fun request(signedIn: () -> Boolean): PenPalRequestModel = make(signedIn)
}
