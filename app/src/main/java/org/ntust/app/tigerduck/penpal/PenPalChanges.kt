package org.ntust.app.tigerduck.penpal

import android.util.Log
import kotlinx.coroutines.CancellationException
import org.ntust.app.tigerduck.demo.DemoPenPals
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.util.logSummary
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What the student changes of their pen pals on the backend (iOS PenPalChanges.swift). For now
 * whether turning a switch off here pauses them all, which the sync-off question reads; a pen pal's
 * own switches and the end of a pairing join it with the pen pal's page.
 */
@Singleton
class PenPalChanges internal constructor(
    private val backend: PenPalBackend,
    /** Whether a sign-in is the demo account's ([DemoPenPals.covers]). */
    private val covers: (SignIn) -> Boolean,
) {
    @Inject constructor(backend: PenPalBackend, demo: DemoPenPals) : this(backend, demo::covers)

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

    private companion object {
        const val TAG = "PenPalChanges"
    }
}
