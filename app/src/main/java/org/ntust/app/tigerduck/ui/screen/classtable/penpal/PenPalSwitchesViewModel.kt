package org.ntust.app.tigerduck.ui.screen.classtable.penpal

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
import org.ntust.app.tigerduck.auth.NotSignedInException
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.data.sharing.ImportedClassTables
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.network.NetworkChecker
import org.ntust.app.tigerduck.network.isOffline
import org.ntust.app.tigerduck.penpal.PenPalAllows
import org.ntust.app.tigerduck.penpal.PenPalChanges
import org.ntust.app.tigerduck.penpal.PenPalShared
import org.ntust.app.tigerduck.shared.account.SignIn
import javax.inject.Inject

/**
 * A pen pal's page (iOS PenPalSwitchesModel): the student's own three switches for them, and the
 * end of the pairing. One change goes at a time; a switch shows its new value while it is sent.
 * Each change runs on [scope], so leaving the page drops none, as the iPhone's tasks run on. One
 * that fails is told by [Failure]. The page goes once the list no longer holds the pen pal, ended
 * here or anywhere else.
 */
@HiltViewModel
class PenPalSwitchesViewModel internal constructor(
    /** The pen pal's pairing id. */
    private val id: String,
    private val store: ImportedClassTableStore,
    private val changes: PenPalChanges,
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
        sessions: AccountSessions,
        network: NetworkChecker,
        @ApplicationScope scope: CoroutineScope,
    ) : this(savedState.get<String>(ARG_ID).orEmpty(), store, changes, { sessions.school.current }, network::isAvailable, scope)

    /** The pen pal as the list holds them; null once they are gone. */
    val person: StateFlow<ImportedPerson?> = store.tables.map(::penPalIn)
        .stateIn(viewModelScope, SharingStarted.Eagerly, penPalIn(store.tables.value))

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

    private val _failure = MutableStateFlow<Failure?>(null)

    /** A change that did not go through, which the page tells until dismissed. */
    val failure: StateFlow<Failure?> = _failure.asStateFlow()

    init {
        // The page may open before the class table page ever read the list, as after a restore;
        // the list as read, not as this page has heard of it yet, says whether they are gone.
        viewModelScope.launch {
            store.load()
            store.tables.collect { _gone.value = penPalIn(it) == null }
        }
    }

    /** Turns the switch [shared] to [value]; null, with nothing sent, while another change is out or with no pen pal. */
    fun set(shared: PenPalShared, value: Boolean): Job? {
        if (busyNow()) return null
        val stored = penPalIn(store.tables.value)?.penPal?.iAllow ?: return null
        sending.value = stored.with(shared, value)
        return change(Failure.CHANGE, onEnd = { sending.value = null }) { changes.allow(shared, value, id, it) }
    }

    /** Ends the pairing; null, with nothing sent, while another change is out. */
    fun end(): Job? {
        if (busyNow()) return null
        ending.value = true
        return change(Failure.END, onEnd = { ending.value = false }) { changes.end(id, it) }
    }

    fun dismissFailed() {
        _failure.value = null
    }

    private fun busyNow() = sending.value != null || ending.value

    /**
     * Runs [make] on [scope], on the main thread, then [onEnd]: the list's write wakes [person] on
     * the main thread before the change returns, so the page never shows the switch's old value
     * between the two. A failure is [penPalFailure]'s.
     */
    private fun change(failed: Failure, onEnd: () -> Unit, make: suspend (SignIn) -> Unit): Job {
        val signIn = signIn()
        return scope.launch(Dispatchers.Main.immediate) {
            try {
                make(signIn)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _failure.value = penPalFailure(e, failed, hasNetwork)
            } finally {
                onEnd()
            }
        }
    }

    private fun penPalIn(tables: ImportedClassTables): ImportedPerson? = tables.people.firstOrNull { it.id == id && it.penPal != null }

    /**
     * Why a change did not go through, which names the page's alert (iOS PenPalSwitchesModel.Failure,
     * tigerduck-app#1230): the network only when the backend was never reached ([penPalFailure]).
     */
    enum class Failure {
        /** The backend could not be reached. */
        OFFLINE,

        /** A switch the backend answered but did not take, or the list could not keep. */
        CHANGE,

        /** An end the backend answered but did not take, or the list could not drop. */
        END,
    }

    companion object {
        /** The route's argument naming the pen pal's pairing id. */
        const val ARG_ID = "id"
    }
}

/**
 * What [error], a change of a pen pal that did not go through, is told as: [PenPalSwitchesViewModel.Failure.OFFLINE] when
 * the device never reached the backend, else [failed]. That is a transport failure ([isOffline]),
 * the one that kept the session's renewal from an answer included, which the
 * [NotSignedInException] of a request with no header carries; or a request with no session at all
 * while the device has no network. iOS says the change failed for a request with no session.
 */
internal fun penPalFailure(
    error: Exception,
    failed: PenPalSwitchesViewModel.Failure,
    hasNetwork: () -> Boolean,
): PenPalSwitchesViewModel.Failure =
    if (isOffline(error) || (error is NotSignedInException && !hasNetwork())) PenPalSwitchesViewModel.Failure.OFFLINE else failed
