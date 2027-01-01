package org.ntust.app.tigerduck.ui.screen.penpals

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableChange
import org.ntust.app.tigerduck.data.sharing.ImportedClassTables
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.network.NetworkChecker
import org.ntust.app.tigerduck.penpal.ClassTableListEdits
import org.ntust.app.tigerduck.penpal.PenPalAllows
import org.ntust.app.tigerduck.penpal.PenPalChanges
import org.ntust.app.tigerduck.penpal.PenPalRefresh
import org.ntust.app.tigerduck.penpal.PenPalShared
import org.ntust.app.tigerduck.penpal.PenPalSwitch
import org.ntust.app.tigerduck.shared.account.SignIn
import javax.inject.Inject

/**
 * A pen pal's page (iOS PenPalPage and PenPalSwitchesModel): what they share, the nickname, the
 * student's own switches for them, and the end of the pairing. One change goes at a time; a switch shows its new value while it is sent.
 * Each change runs on [scope], so leaving the page drops none, as the iPhone's tasks run on. One
 * that fails is told by [PenPalChangeFailure]. The page goes once the list no longer holds the pen pal, ended
 * here or anywhere else.
 */
@HiltViewModel
class PenPalPageViewModel internal constructor(
    /** The pen pal's pairing id. */
    private val id: String,
    private val store: ImportedClassTableStore,
    private val changes: PenPalChanges,
    private val edits: ClassTableListEdits,
    /** Each pen pal's assignments, by pairing id ([PenPalRefresh.assignments]). */
    assignments: StateFlow<Map<String, PenPalRefresh.HeldAssignments>>,
    /** The sign-in a change is made under, read as it is made. */
    private val signIn: () -> SignIn,
    /** Whether the device has a network ([NetworkChecker.isAvailable]), read as a change fails. */
    private val hasNetwork: () -> Boolean,
    private val scope: CoroutineScope,
) : ViewModel() {
    @OptIn(StartsAccountWork::class)
    @Inject constructor(
        savedState: SavedStateHandle,
        store: ImportedClassTableStore,
        changes: PenPalChanges,
        edits: ClassTableListEdits,
        refresh: PenPalRefresh,
        sessions: AccountSessions,
        network: NetworkChecker,
        @ApplicationScope scope: CoroutineScope,
    ) : this(
        savedState.get<String>(PenPalRoutes.ARG_ID).orEmpty(), store, changes, edits, refresh.assignments,
        { sessions.school.current }, network::isAvailable, scope,
    )

    /** The pen pal as the list holds them; null once they are gone. */
    val person: StateFlow<ImportedPerson?> = store.tables.map(::penPalIn)
        .stateIn(viewModelScope, SharingStarted.Eagerly, penPalIn(store.tables.value))

    /** The pen pal as a class table would draw them: null while this device's own sync pauses them all. */
    private val drawn: StateFlow<ImportedPerson?> = store.drawnTables.map(::penPalIn)
        .stateIn(viewModelScope, SharingStarted.Eagerly, penPalIn(store.drawnTables.value))

    /** Whether their class table may be shown now. */
    val showsClassTable: StateFlow<Boolean> = drawn.map { it?.penPal?.mayRead(PenPalShared.CLASS_TABLE) == true }
        .stateIn(viewModelScope, SharingStarted.Eagerly, drawn.value?.penPal?.mayRead(PenPalShared.CLASS_TABLE) == true)

    /** Their unfinished assignments; null while they share none or none were read. */
    val assignments: StateFlow<SharedPenPalAssignments?> = combine(drawn, assignments, SharedPenPalAssignments::of)
        .stateIn(viewModelScope, SharingStarted.Eagerly, SharedPenPalAssignments.of(drawn.value, assignments.value))

    private val _gone = MutableStateFlow(false)

    /** Whether the list has been read and holds the pen pal no longer: the page closes itself. */
    val gone: StateFlow<Boolean> = _gone.asStateFlow()

    /** The switches being sent, the stored ones with one turned. */
    private val sending = MutableStateFlow<PenPalAllows?>(null)
    private val ending = MutableStateFlow(false)

    /** The switches as shown: those being sent, else those the list holds. */
    val shownAllows: StateFlow<PenPalAllows?> = combine(sending, person) { sending, person -> sending ?: person?.penPal?.iAllow }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Whether a change is out, so no other can start. */
    val isBusy: StateFlow<Boolean> = combine(sending, ending) { sending, ending -> sending != null || ending }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val _failure = MutableStateFlow<PenPalChangeFailure?>(null)

    /** A change that did not go through, which the page tells until dismissed. */
    val failure: StateFlow<PenPalChangeFailure?> = _failure.asStateFlow()

    init {
        // The page may open before the class table page ever read the list, as after a restore;
        // the list as read, not as this page has heard of it yet, says whether they are gone.
        viewModelScope.launch {
            store.load()
            store.tables.collect { _gone.value = penPalIn(it) == null }
        }
    }

    /** Shows their class table, which the class table page then draws. */
    fun showClassTable() = store.show(id)

    /** Names them [nickname]; one the list could not keep is told. */
    fun rename(nickname: String) {
        val signIn = signIn()
        scope.launch(Dispatchers.Main.immediate) {
            if (edits.rename(id, nickname, signIn) == ImportedClassTableChange.FAILED) _failure.value = PenPalChangeFailure.SAVE
        }
    }

    /** Turns the switch [shared] to [value]; null, with nothing sent, while another change is out or with no pen pal. */
    fun set(shared: PenPalSwitch, value: Boolean): Job? {
        if (busyNow()) return null
        val stored = penPalIn(store.tables.value)?.penPal?.iAllow ?: return null
        sending.value = stored.with(shared, value)
        return change(PenPalChangeFailure.CHANGE, onEnd = { sending.value = null }) { changes.allow(shared, value, id, it) }
    }

    /** Ends the pairing, [blocking] them too; null, with nothing sent, while another change is out. */
    fun end(blocking: Boolean): Job? {
        val person = penPalIn(store.tables.value)
        if (busyNow() || person == null) return null
        ending.value = true
        return change(PenPalChangeFailure.END, onEnd = { ending.value = false }) { changes.end(person, blocking, it) }
    }

    fun dismissFailed() {
        _failure.value = null
    }

    private fun busyNow() = sending.value != null || ending.value

    /**
     * Runs [make] on [scope], on the main thread, then [onEnd]: the list's write wakes [person] on
     * the main thread before the change returns, so the page never shows the switch's old value
     * between the two. A failure is [PenPalChangeFailure.of]'s.
     */
    private fun change(failed: PenPalChangeFailure, onEnd: () -> Unit, make: suspend (SignIn) -> Unit): Job {
        val signIn = signIn()
        return scope.launch(Dispatchers.Main.immediate) {
            try {
                make(signIn)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _failure.value = PenPalChangeFailure.of(e, failed, hasNetwork)
            } finally {
                onEnd()
            }
        }
    }

    private fun penPalIn(tables: ImportedClassTables): ImportedPerson? = tables.people.firstOrNull { it.id == id && it.penPal != null }
}
