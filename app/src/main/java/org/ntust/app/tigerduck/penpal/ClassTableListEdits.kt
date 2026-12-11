package org.ntust.app.tigerduck.penpal

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableChange
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.di.IoDispatcher
import org.ntust.app.tigerduck.shared.account.SignIn
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The student's edits of the class table list, from the list and the class table's own menu, each
 * under the sign-in the screen read. A rename or a move is written to the list and recorded in the
 * `pen_pals` document in one step ([PenPalPreferences.editingList]), as iOS's list store records
 * each edit (ImportedClassTableStore.onEdit, PenPalPreferences.recordList); a document it changed
 * is sent ([PenPalsSyncer.requestSync]). Without the recording, the next adopt of the server's copy
 * would put a pen pal's old nickname or place back. A deletion takes an imported class table alone,
 * which the document never names. The own nickname lives in the document only.
 */
@Singleton
class ClassTableListEdits internal constructor(
    private val store: ImportedClassTableStore,
    /** Asked for on each use, so it is built where it may read its stored copy. */
    private val preferences: suspend () -> PenPalPreferences,
    /** Sends the `pen_pals` document after a change made here ([PenPalsSyncer.requestSync]). */
    private val requestSync: (SignIn) -> Unit,
) {
    @Inject constructor(
        store: ImportedClassTableStore,
        preferences: dagger.Lazy<PenPalPreferences>,
        syncer: PenPalsSyncer,
        @IoDispatcher io: CoroutineDispatcher,
    ) : this(store, { withContext(io) { preferences.get() } }, syncer::requestSync)

    /** Names [id] [nickname], trimmed; a pen pal named their default nickname is recorded as having none. */
    suspend fun rename(id: String, nickname: String, signIn: SignIn): ImportedClassTableChange =
        recorded(signIn) { store.rename(id, nickname, signIn) }

    /** Moves [id] into [placement], before [before] there or last; see [ImportedClassTableStore.move]. */
    suspend fun move(id: String, placement: ImportedPerson.Placement, before: String?, signIn: SignIn): ImportedClassTableChange =
        recorded(signIn) { store.move(id, placement, before, signIn) }

    /** Deletes an imported class table; a pen pal is SKIPPED, as only ending the pairing removes one. */
    suspend fun delete(id: String, signIn: SignIn): ImportedClassTableChange = store.delete(id, signIn)

    /** Sets the student's own nickname, trimmed; a blank one names the own class table by the student ID again. */
    suspend fun renameOwn(nickname: String, signIn: SignIn) {
        if (preferences().setOwnNickname(nickname.trim(), signIn)) requestSync(signIn)
    }

    /**
     * Runs [write] and, once it saved, records the list it left, with no adopt between the two.
     * Every other write that names, places or adds a pen pal runs in such a step too, so the list
     * as it stands after the write holds them as the write left them.
     */
    private suspend fun recorded(signIn: SignIn, write: suspend () -> ImportedClassTableChange): ImportedClassTableChange {
        val preferences = preferences()
        var changed = false
        val change = preferences.editingList {
            write().also { if (it == ImportedClassTableChange.SAVED) changed = preferences.recordList(store.tables.value.people, signIn) }
        }
        if (changed) requestSync(signIn)
        return change
    }
}
