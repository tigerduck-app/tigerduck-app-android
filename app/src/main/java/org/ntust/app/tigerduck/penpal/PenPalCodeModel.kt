package org.ntust.app.tigerduck.penpal

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.demo.DemoPenPals
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.util.logSummary
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * The student showing a pairing code, for one sign-in (iOS PenPalCodeModel, PenPalPairing.swift:
 * 87-219). The code sheet calls [poll] every [pollDelayMillis] while it is on screen: it issues a code when there
 * is none, and reads the state of the one there is. The backend decides when a code has gone, never
 * this device's clock: a code gone, refused or no longer found is forgotten, and the next poll
 * issues another. A request shows its student as [State.asker] until this student answers it
 * ([accept], [refuse]); a pairing shows as [State.paired], and the pen pal list is read at once.
 * [close], as the sheet is dismissed, takes the code back unless it paired.
 *
 * The demo account shows [PenPalLink.DEMO], a code the backend never issues, a new one every 10
 * minutes, and sends nothing. A code is a secret for its 10 minutes: nothing here logs one.
 */
class PenPalCodeModel internal constructor(
    val signIn: SignIn,
    studentId: String?,
    private val backend: PenPalBackend,
    /** Why this device may not pair now ([PenPalGate.blocked]), or null when it may. */
    private val blocked: () -> PenPalPairingFailure?,
    /** Whether [signIn] is the demo account's ([DemoPenPals.covers]). */
    private val demoAccount: Boolean,
    /** Reads the pen pal list once a pairing is made ([PenPalRefresh.refresh]). */
    private val refresh: suspend (SignIn) -> Unit,
    /** Names the pen pal just paired ([PenPalRefresh.name]). */
    private val naming: suspend (id: String, nickname: String, signIn: SignIn) -> Unit,
    private val clock: () -> Instant,
    /** Where the read after a pairing and the take-back at the close run, past the sheet's own life. */
    private val scope: CoroutineScope,
) {
    constructor(
        signIn: SignIn,
        studentId: String?,
        backend: PenPalBackend,
        gate: PenPalGate,
        refresh: PenPalRefresh,
        demo: DemoPenPals,
        /** Whether anyone is signed in to the school account now. */
        signedIn: () -> Boolean,
        clock: () -> Instant,
        scope: CoroutineScope,
    ) : this(
        signIn, studentId, backend, { gate.blocked(signIn, signedIn()) }, demo.covers(signIn), refresh::refresh, refresh::name,
        clock, scope,
    )

    /** A code issued to this student, by the [id] its owner reads it with; [link] is what the QR code holds. */
    data class Code(val id: String, val link: String, val expiresAt: Instant) {
        // The link carries the code, a secret for its 10 minutes: never in a log line.
        override fun toString(): String = "Code(expiresAt=$expiresAt)"
    }

    /**
     * What the sheet shows: the [code], whose [owner] it is (the student ID alone until the school's
     * name is read), the student who [asker] asked with it, the pen pal [paired] with it, a
     * [failure] to tell, and whether an answer to the request [isAnswering] is under way.
     */
    data class State(
        val code: Code? = null,
        val owner: PenPalStudent? = null,
        val asker: PenPalStudent? = null,
        val paired: PairedPenPal? = null,
        val failure: PenPalPairingFailure? = null,
        val isAnswering: Boolean = false,
    )

    private val _state = MutableStateFlow(State(owner = studentId?.let { PenPalStudent(it, null) }))

    val state: StateFlow<State> = _state.asStateFlow()

    @Volatile
    private var closed = false

    // Read once a model: the name the school holds changes with no code.
    @Volatile
    private var ownerRead = false

    // One poll at a time: a rotation's new sheet polls while the old one's issue is still out, and a
    // second issue would leave the first code live.
    private val polling = Mutex()

    // Counts the answers to a request, so a read sent before one is dropped once it has landed.
    private val answers = AtomicInteger()

    /** How many codes in a row could not be issued. */
    @Volatile
    private var unissued = 0

    /** How long to wait before the next [poll]: 2 s, twice as long after each code that could not be issued, up to 32 s. */
    val pollDelayMillis: Long get() = POLL_MILLIS shl unissued.coerceAtMost(MAX_DOUBLINGS)

    /** False while this device may not pair, as after a visit to the settings that left TigerSync off. */
    val mayPairNow: Boolean get() = blocked() == null

    /**
     * Issues a code when there is none, else reads the one there is. Nothing while closed, paired,
     * answering a request, showing a failure that stays ([PenPalPairingFailure.mayPassByItself]), or
     * while another poll is under way.
     */
    suspend fun poll() {
        if (!polling.tryLock()) return
        try {
            pollOnce()
        } finally {
            polling.unlock()
        }
    }

    private suspend fun pollOnce() {
        // Read before the state, so an answer that starts after these checks is seen at the write.
        val asked = answers.get()
        val now = _state.value
        if (closed || now.paired != null || now.isAnswering) return
        if (now.failure?.mayPassByItself == false) return
        if (demoAccount) return showDemoCode(now.code)
        val code = now.code ?: return issue()
        val read = try {
            backend.code(code.id, signIn)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if ((e as? PenPalRefusedException)?.refusal == PenPalRefusal.CODE_NOT_FOUND) {
                settle(code, asked) { it.copy(code = null, asker = null, failure = null) }
            } else {
                // The next poll reads again, and nobody is paired without this student's answer.
                Log.w(TAG, "pairing code read failed: ${e.logSummary()}")
            }
            return
        }
        val penPal = read.penPal
        when {
            read.status == PenPalCodeState.Status.WAITING -> settle(code, asked) { it.copy(asker = null, failure = null) }
            // A failed accept's failure stands over the request until the student dismisses it.
            read.status == PenPalCodeState.Status.ASKED -> settle(code, asked) { it.copy(asker = read.student) }
            read.status == PenPalCodeState.Status.PAIRED && penPal != null ->
                if (settle(code, asked) { it.paired(penPal) }) scope.launch { refresh(signIn) }
            // Gone, refused, or paired with someone whose pairing has ended since.
            else -> settle(code, asked) { it.copy(code = null, asker = null, failure = null) }
        }
    }

    /**
     * Applies [change] to a read of [code] sent once [asked] answers had gone out, in one step with
     * the checks that it still stands: the same code, open, no answer under way or landed since, as
     * an accept runs on another thread. Returns whether it was applied.
     */
    private fun settle(code: Code, asked: Int, change: (State) -> State): Boolean {
        var applied = false
        _state.update {
            applied = it.code == code && !closed && !it.isAnswering && answers.get() == asked
            if (applied) change(it) else it
        }
        return applied
    }

    /**
     * Pairs with the student who asked. A request that left forgets the code without a word; any
     * other refusal shows. An accept that got no answer keeps the request under its failure, which
     * asks again once dismissed: it stands on the backend, and the next read says whether it still
     * does. Everything before the request runs at once, so a close right after the call already sees
     * the accept under way.
     */
    suspend fun accept() {
        val now = _state.value
        val code = now.code ?: return
        if (now.asker == null || now.isAnswering) return
        // Busy first, then counted: a poll that read the count after it sees the accept under way.
        _state.update { it.copy(isAnswering = true, failure = null) }
        answers.incrementAndGet()
        try {
            val penPal = backend.accept(code.id, signIn)
            if (signIn.isCurrent) {
                _state.update { it.paired(penPal) }
                scope.launch { refresh(signIn) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val failure = PenPalPairingFailure.of(e)
            // The code is spent, and the sheet shows the next one.
            _state.update {
                when {
                    failure == PenPalPairingFailure.CODE_GONE -> it.copy(code = null, asker = null)
                    failure.mayPassByItself -> it.copy(failure = failure)
                    else -> it.copy(asker = null, failure = failure)
                }
            }
        } finally {
            _state.update { it.copy(isAnswering = false) }
        }
    }

    /** Refuses the request: the backend refuses one by ending its code, and the next poll issues another. */
    suspend fun refuse() {
        val now = _state.value
        val code = now.code ?: return
        if (now.isAnswering) return
        answers.incrementAndGet()
        forget(code)
        takeBack(code.id)
    }

    /**
     * Ends the model, as its sheet is dismissed: no poll after it, and the code is taken back
     * unless it paired or is the demo's. An accept under way decides first: a take-back sent beside
     * it would refuse the request just accepted. Returns the take-back, run on the model's scope.
     */
    fun close(): Job? {
        closed = true
        val now = _state.value
        if (now.paired != null || demoAccount || (now.code == null && !now.isAnswering)) return null
        return scope.launch {
            val settled = _state.first { !it.isAnswering }
            val code = settled.code ?: return@launch
            if (settled.paired == null) takeBack(code.id)
        }
    }

    /** Names the pen pal just paired; a blank [nickname] keeps the default. */
    suspend fun name(nickname: String) {
        val paired = _state.value.paired ?: return
        naming(paired.id, nickname, signIn)
    }

    /** The failure shown was dismissed: the next poll tries again. */
    fun dismissFailure() {
        _state.update { it.copy(failure = null) }
    }

    private fun showDemoCode(code: Code?) {
        val now = clock()
        if (code != null && code.expiresAt > now) return
        _state.update { it.copy(code = Code(UUID.randomUUID().toString(), PenPalLink.DEMO, now.plus(DEMO_LIFETIME)), failure = null) }
    }

    private suspend fun issue() {
        _state.update { it.copy(code = null, asker = null) }
        blocked()?.let { failure ->
            _state.update { it.copy(failure = failure) }
            return
        }
        // Not called off once sent: a code issued is either shown, or taken back after a close.
        val issued = withContext(NonCancellable) {
            val issued = try {
                backend.issueCode(signIn)
            } catch (e: Exception) {
                unissued++
                _state.update { it.copy(failure = PenPalPairingFailure.of(e)) }
                return@withContext null
            }
            if (closed || !signIn.isCurrent) {
                takeBack(issued.id)
                return@withContext null
            }
            unissued = 0
            _state.update { it.copy(code = Code(issued.id, issued.link, issued.expiresAt), failure = null) }
            issued
        } ?: return
        if (!ownerRead) readOwner(issued.code)
    }

    private suspend fun readOwner(code: String) {
        val owner = try {
            backend.owner(code, signIn)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The student ID stands alone under the code, and the next code reads again.
            Log.w(TAG, "own name not read: ${e.logSummary()}")
            return
        }
        ownerRead = true
        _state.update { it.copy(owner = owner) }
    }

    private fun State.paired(penPal: ListedPenPal): State = copy(asker = null, paired = PairedPenPal.of(penPal), failure = null)

    private fun forget(code: Code) {
        _state.update { if (it.code == code) it.copy(code = null, asker = null, failure = null) else it }
    }

    private suspend fun takeBack(id: String) {
        try {
            backend.takeBack(id, signIn)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A code that could not be taken back pairs nobody without an accept, and ends in 10 minutes.
            Log.w(TAG, "pairing code not taken back: ${e.logSummary()}")
        }
    }

    private companion object {
        const val TAG = "PenPalCode"
        const val POLL_MILLIS = 2_000L
        const val MAX_DOUBLINGS = 4
        val DEMO_LIFETIME: Duration = Duration.ofMinutes(10)
    }
}
