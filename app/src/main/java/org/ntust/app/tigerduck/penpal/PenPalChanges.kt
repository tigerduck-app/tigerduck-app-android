package org.ntust.app.tigerduck.penpal

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableChange
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore.ETagChange
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.demo.DemoPenPals
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.util.logSummary
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What the student changes of their pen pals on the backend (iOS PenPalChanges.swift): their own
 * switches for one pen pal, the end of a pairing, and whether turning a switch off here pauses them
 * all, which the sync-off question reads. The list takes a change only after the backend did. The
 * demo's pen pal is on no backend, so its changes are the list's alone.
 */
@Singleton
class PenPalChanges internal constructor(
    private val backend: PenPalBackend,
    /** Whether a sign-in is the demo account's ([DemoPenPals.covers]). */
    private val covers: (SignIn) -> Boolean,
    private val store: ImportedClassTableStore,
    /** Reads the pen pals again, on the application's scope ([PenPalTriggers.requestRead]). */
    private val readListAgain: (SignIn) -> Unit,
) {
    @Inject constructor(backend: PenPalBackend, demo: DemoPenPals, store: ImportedClassTableStore, triggers: PenPalTriggers) :
        this(backend, demo::covers, store, triggers::requestRead)

    /**
     * Held by each change from its request to its write, so a second one, as from the page left
     * and opened again while the first was out, is sent after it and its answer lands last.
     */
    private val order = Mutex()

    /**
     * Sets the student's own switch [shared] for the pen pal [id] to [value]: the switch alone is
     * sent, and the list keeps `i_allow` as the backend answers it. A pairing the backend no longer
     * has leaves the list. Throws when the switch was not sent, the list unchanged, or the list
     * could not keep it.
     */
    suspend fun allow(shared: PenPalShared, value: Boolean, id: String, signIn: SignIn) = order.withLock {
        val answered = try {
            if (covers(signIn)) null else backend.allow(PenPalAllowChange.of(shared, value), id, signIn).iAllow
        } catch (e: PenPalRefusedException) {
            if (e.refusal != PenPalRefusal.PEN_PAL_NOT_FOUND) throw e
            return@withLock remove(id, signIn)
        }
        edit(signIn) { people ->
            people.map { person ->
                val record = person.penPal?.takeIf { person.id == id } ?: return@map person
                person.copy(penPal = record.copy(iAllow = answered ?: record.iAllow.with(shared, value)))
            }
        }
    }

    /**
     * Whether this device is the last of the student's with TigerSync and course sync both on, as
     * the backend holds them, so that turning either off here pauses every pen pal; null when the
     * backend did not say, or could not be read, and the student is asked then. The list is read
     * whole, without its ETag, which a 304 would answer with nothing. The demo's pen pal pauses for
     * nothing.
     */
    suspend fun isLastSharingDevice(signIn: SignIn): Boolean? {
        if (covers(signIn)) return false
        return try {
            backend.list(etag = null, signIn)?.value?.lastSharingDevice
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "last sharing device not read: ${e.logSummary()}")
            null
        }
    }

    /**
     * Ends the pairing with the pen pal [id], who then leaves the list; one the other student or
     * another device ended first leaves it too. Throws when the end was not sent, the pen pal kept,
     * or the list could not drop them.
     */
    suspend fun end(id: String, signIn: SignIn) = order.withLock {
        try {
            if (!covers(signIn)) backend.end(id, signIn)
        } catch (e: PenPalRefusedException) {
            if (e.refusal != PenPalRefusal.PEN_PAL_NOT_FOUND) throw e
        }
        remove(id, signIn)
    }

    private suspend fun remove(id: String, signIn: SignIn) = edit(signIn) { people ->
        people.filterNot { it.id == id && it.penPal != null }
    }

    /**
     * Saves the list as [change] leaves it, then reads it again whole. The ETag held names the list
     * before the change, which the backend's could match again once another device undoes the
     * change, and a read that began before the change could land after it with the older list. The
     * demo's list is read by nothing. Throws, after that read, when the list could not be saved.
     */
    private suspend fun edit(signIn: SignIn, change: (List<ImportedPerson>) -> List<ImportedPerson>) {
        val written = store.update(signIn, ETagChange.Clear, edit = change)
        if (!covers(signIn)) readListAgain(signIn)
        if (written == ImportedClassTableChange.FAILED) throw IOException("pen pals: the class table list could not be saved")
    }

    private companion object {
        const val TAG = "PenPalChanges"
    }
}
