package org.ntust.app.tigerduck.ui.screen.classtable.sharing

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableChange
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.data.sharing.ImportedClassTables
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.di.IoDispatcher
import org.ntust.app.tigerduck.penpal.ClassTableListEdits
import org.ntust.app.tigerduck.penpal.PenPalGate
import org.ntust.app.tigerduck.penpal.PenPalPreferences
import org.ntust.app.tigerduck.shared.account.SignIn
import javax.inject.Inject

/**
 * The Class tables list: imported class tables and pen pals by placement, renamed, deleted and
 * moved there as on the class table page, each edit under the sign-in standing as it is made and
 * recorded for the pen pals' document ([ClassTableListEdits]); and the student's own nickname.
 * Ported from iOS `ClassTableListView`.
 */
@HiltViewModel
class ClassTableListViewModel internal constructor(
    private val store: ImportedClassTableStore,
    private val edits: ClassTableListEdits,
    /** Whether the device's own sync pauses the pen pals, which marks each paused ([PenPalGate.ownSyncPausesPenPals]). */
    val pausesPenPals: StateFlow<Boolean>,
    /** The own nickname ([PenPalPreferences.ownNickname]). */
    ownNickname: Flow<String>,
    private val signIn: () -> SignIn,
) : ViewModel() {
    @OptIn(StartsAccountWork::class)
    @Inject constructor(
        store: ImportedClassTableStore,
        edits: ClassTableListEdits,
        gate: PenPalGate,
        preferences: dagger.Lazy<PenPalPreferences>,
        sessions: AccountSessions,
        @IoDispatcher io: CoroutineDispatcher,
    ) : this(
        store, edits, gate.ownSyncPausesPenPals,
        // Built where it may read its stored copy.
        flow { emitAll(withContext(io) { preferences.get() }.ownNickname) },
        { sessions.school.current },
    )

    val tables: StateFlow<ImportedClassTables> = store.tables

    /**
     * The student's own nickname, empty for none, which the own row's rename starts from; null
     * until it is read, so a rename never starts from a blank one and saves it over the stored one.
     */
    val ownNickname: StateFlow<String?> = ownNickname.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _saveFailed = MutableStateFlow(false)

    /** A change the store could not write, which the page reports until dismissed. */
    val saveFailed: StateFlow<Boolean> = _saveFailed.asStateFlow()

    init {
        // The list may open before the class table page ever read the store.
        viewModelScope.launch { store.load() }
    }

    fun rename(id: String, nickname: String) = change { edits.rename(id, nickname, it) }

    /** Deleting the shown person shows the user's own class table again, as on the class table page. */
    fun delete(id: String) = change { edits.delete(id, it) }

    /** Moves [id] into [placement], before [before] there or last; see [ImportedClassTableStore.move]. */
    fun move(id: String, placement: ImportedPerson.Placement, before: String?) = change { edits.move(id, placement, before, it) }

    /** Sets the student's own nickname; a blank one names the own class table by the student ID again. */
    fun renameOwn(nickname: String) {
        val signIn = signIn()
        viewModelScope.launch { edits.renameOwn(nickname, signIn) }
    }

    fun dismissSaveFailed() {
        _saveFailed.value = false
    }

    private fun change(write: suspend (SignIn) -> ImportedClassTableChange) {
        val signIn = signIn()
        viewModelScope.launch {
            if (write(signIn) == ImportedClassTableChange.FAILED) _saveFailed.value = true
        }
    }
}
