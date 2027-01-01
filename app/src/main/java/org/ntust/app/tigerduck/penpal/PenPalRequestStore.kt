package org.ntust.app.tigerduck.penpal

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.auth.session.AccountScoped
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.demo.DemoPenPals
import org.ntust.app.tigerduck.inbox.PenPalNews
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.util.logSummary
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The pen pal requests that wait on either side (iOS PenPalRequestStore.swift). The pen pal list
 * names the received ones by id, so they are read only when it names others than the ones held here
 * ([listed]), or when their page opens ([load]). What each request says is held only while the app
 * runs; the ids that wait are kept, for the dot on the page's button at the next start.
 *
 * Every change ([ask], [accept], [refuse], [withdraw], [report]) goes under one sign-in and is read
 * back, as it can move more than the request it names. The demo's requests are on no backend: an
 * answer only drops them.
 */
@Singleton
class PenPalRequestStore internal constructor(
    private val prefs: SharedPreferences,
    private val backend: PenPalBackend,
    private val demoBlocks: DemoPenPalBlocks,
    /** Whether a sign-in is the demo account's ([DemoPenPals.covers]). */
    private val covers: (SignIn) -> Boolean,
    /** Why a sign-in cannot pair now ([PenPalGate.blocked]), or null when it may try. */
    private val blocked: (SignIn) -> PenPalPairingFailure?,
    /** Reads the pen pals again, on the application's scope ([PenPalTriggers.requestRead]). */
    private val refreshPenPals: (SignIn) -> Unit,
    /** Told of the received requests at each read and each answer, in order ([PenPalNews.noteRequests]). */
    private val noteReceived: (List<PenPalRequestLists.Received>, SignIn) -> Unit = { _, _ -> },
) : AccountScoped {
    // Lazy: the read of the pen pals, which the triggers start, tells this store of each list.
    @Inject constructor(
        @ApplicationContext context: Context,
        backend: PenPalBackend,
        demoBlocks: DemoPenPalBlocks,
        demo: DemoPenPals,
        gate: PenPalGate,
        authService: dagger.Lazy<AuthService>,
        triggers: dagger.Lazy<PenPalTriggers>,
        news: PenPalNews,
    ) : this(
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE), backend, demoBlocks, demo::covers,
        { gate.blocked(it, signedIn = authService.get().authState.value) }, { triggers.get().requestRead(it) }, news::noteRequests,
    )

    data class State(
        /** Null until read. */
        val requests: PenPalRequestLists? = null,
        /** The students an answer, a withdrawal or a report is on its way for. */
        val answering: Set<String> = emptySet(),
        /** How many received requests wait, as last listed. */
        val waiting: Int = 0,
    )

    /** What became of a request made by student ID. */
    sealed interface Asked {
        data object Sent : Asked

        /** The other student had asked too, which pairs the two at once. */
        data object Paired : Asked

        data class Failed(val failure: PenPalPairingFailure) : Asked
    }

    private val lock = Any()

    // Raised by each read and each change, so that a read that began before a change is dropped. Under [lock].
    private var turn = 0

    /** How many reads are under way. Under [lock]. */
    private var reading = 0

    /** The change under way for each student, by a mark of its own, so an account's late one ends no other's. Under [lock]. */
    private val changes = HashMap<String, Any>()

    private val _state = MutableStateFlow(State(waiting = keptIds().size))
    val state: StateFlow<State> = _state.asStateFlow()

    private fun keptIds(): Set<String> = prefs.getStringSet(KEY_WAITING, null).orEmpty().toSet()

    override fun forgetAccount() = synchronized(lock) {
        turn++
        changes.clear()
        prefs.edit().remove(KEY_WAITING).apply()
        _state.value = State()
    }

    /**
     * Follows a read of the pen pal list, which left [people] and names the received requests that
     * wait; [ids] is null when the list had not changed. A read of the requests that failed is made
     * up for then, and one under way, which may be older than the list, is read again. One sent to
     * a student who is among the pen pals now was accepted. Answers whether they were read anew.
     */
    suspend fun listed(people: List<ImportedPerson>, ids: List<String>?, signIn: SignIn): Boolean {
        val stale = signIn.ifCurrent {
            synchronized(lock) {
                val overtaken = ids != null && reading > 0
                if (overtaken) turn++
                if (ids != null) keepWaiting(ids.toSet())
                val requests = _state.value.requests
                val penPals = people.filter { it.penPal != null }.mapNotNullTo(HashSet()) { it.studentId }
                overtaken || requests?.sent.orEmpty().any { it.student.studentId in penPals } ||
                    keptIds() != requests?.waiting.orEmpty().mapTo(HashSet()) { it.id }
            }
        }
        return stale == true && load(signIn)
    }

    /** Whether the requests were read, or a newer read or change took this one's place. */
    suspend fun load(signIn: SignIn): Boolean {
        if (covers(signIn)) return false
        // Asked with the count, so a read of a student who left ends no read of the next one's.
        val mine = signIn.ifCurrent { synchronized(lock) { reading++; ++turn } } ?: return false
        // Under way until its answer is shown, so a list that lands any time before has it read again.
        try {
            val answer = backend.requests(signIn)
            signIn.ifCurrent { synchronized(lock) { if (mine == turn) { showLocked(answer); noteReceived(answer.received, signIn) } } }
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "pen pal requests not read: ${e.logSummary()}")
            return synchronized(lock) { mine != turn }
        } finally {
            synchronized(lock) { reading-- }
        }
    }

    /** Shows [requests] as read: the demo's, which nothing reads. */
    fun show(requests: PenPalRequestLists, signIn: SignIn) {
        signIn.ifCurrent { synchronized(lock) { showLocked(requests) } }
    }

    private fun showLocked(requests: PenPalRequestLists) {
        _state.value = _state.value.copy(requests = requests)
        keepWaiting(requests.waiting.mapTo(HashSet()) { it.id })
    }

    private fun keepWaiting(ids: Set<String>) {
        if (keptIds() != ids) prefs.edit().putStringSet(KEY_WAITING, ids).apply()
        if (_state.value.waiting != ids.size) _state.value = _state.value.copy(waiting = ids.size)
    }

    /** Why the requests cannot be shown after a read that failed. */
    fun whyUnread(signIn: SignIn): PenPalPairingFailure = blocked(signIn) ?: PenPalPairingFailure.UNREACHABLE

    /** Asks the student with [studentId]. The backend does not say whether there is one. */
    suspend fun ask(studentId: String, signIn: SignIn): Asked {
        blocked(signIn)?.let { return Asked.Failed(it) }
        if (studentId in _state.value.answering) return Asked.Failed(PenPalPairingFailure.UNREACHABLE)
        var paired = false
        val failure = change(studentId, signIn, mayChangePenPals = true) { paired = backend.request(studentId, signIn) != null }
        return if (failure != null) Asked.Failed(failure) else if (paired) Asked.Paired else Asked.Sent
    }

    /** Each of the changes below answers why it failed, or null once done. */
    suspend fun accept(request: PenPalRequestLists.Received, signIn: SignIn): PenPalPairingFailure? {
        if (covers(signIn)) return PenPalPairingFailure.UNAVAILABLE_IN_DEMO
        blocked(signIn)?.let { return it }
        return change(request.student.studentId, signIn, endsRequest = true, mayChangePenPals = true) { backend.acceptRequest(request.id, signIn) }
    }

    /** Refuses a request, or clears a withdrawn one. */
    suspend fun refuse(request: PenPalRequestLists.Received, blocking: Boolean, signIn: SignIn): PenPalPairingFailure? {
        val student = request.student
        val failure = change(student.studentId, signIn, endsRequest = true) { backend.refuseRequest(student.studentId, blocking, signIn) }
        if (blocking && covers(signIn)) demoBlocks.add(PenPalBlock(student.studentId, student.name), signIn)
        return failure
    }

    suspend fun withdraw(request: PenPalRequestLists.Sent, signIn: SignIn): PenPalPairingFailure? =
        change(request.student.studentId, signIn, endsRequest = true) { backend.withdrawRequest(request.student.studentId, signIn) }

    suspend fun report(report: PenPalReport, signIn: SignIn): PenPalPairingFailure? {
        if (covers(signIn)) return PenPalPairingFailure.UNAVAILABLE_IN_DEMO
        if (report.studentId in _state.value.answering) return PenPalPairingFailure.UNREACHABLE
        return change(report.studentId, signIn, endsRequest = report.block, mayChangePenPals = true) { backend.report(report, signIn) }
    }

    /**
     * Runs [send] for [studentId], once at a time for each. A request that was answered or withdrawn
     * elsewhere is no failure: the lists then show what became of it.
     */
    private suspend fun change(
        studentId: String,
        signIn: SignIn,
        endsRequest: Boolean = false,
        mayChangePenPals: Boolean = false,
        send: suspend () -> Unit,
    ): PenPalPairingFailure? {
        val mark = Any()
        val begun = signIn.ifCurrent {
            synchronized(lock) {
                if (studentId in changes) return@synchronized false
                changes[studentId] = mark
                turn++
                showAnswering()
                true
            }
        }
        if (begun != true) return null
        try {
            try {
                if (covers(signIn)) drop(studentId, signIn) else send()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val refusal = (e as? PenPalRefusedException)?.refusal
                if (refusal != PenPalRefusal.REQUEST_GONE && refusal != PenPalRefusal.REQUEST_NOT_FOUND) {
                    return if (signIn.isCurrent) PenPalPairingFailure.of(e) else null
                }
            }
            if (!signIn.isCurrent || covers(signIn)) return null
            if (endsRequest) drop(studentId, signIn)
            load(signIn)
            if (mayChangePenPals) refreshPenPals(signIn)
            return null
        } finally {
            synchronized(lock) {
                if (changes[studentId] === mark) changes.remove(studentId)
                showAnswering()
            }
        }
    }

    private fun showAnswering() {
        _state.value = _state.value.copy(answering = changes.keys.toSet())
    }

    private fun drop(studentId: String, signIn: SignIn) {
        signIn.ifCurrent {
            synchronized(lock) {
                val requests = _state.value.requests ?: return@synchronized
                val left = PenPalRequestLists(
                    requests.received.filter { it.student.studentId != studentId },
                    requests.sent.filter { it.student.studentId != studentId },
                )
                showLocked(left)
                noteReceived(left.received, signIn)
            }
        }
    }

    private companion object {
        const val TAG = "PenPalRequests"
        const val PREFS_NAME = "pen_pal_requests"
        const val KEY_WAITING = "waiting"
    }
}
