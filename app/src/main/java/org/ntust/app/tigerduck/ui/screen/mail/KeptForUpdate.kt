package org.ntust.app.tigerduck.ui.screen.mail

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.shared.RequestStop

/**
 * Keeps a mail being written while an update is required (#611), beside the composer's sends, which
 * keep theirs under the same id: every write of that record goes through [writing], one at a time,
 * and a send begun since a block's record was asked for owns it, so the block neither writes over it
 * nor takes it away. Called on the main thread; the records are written on [io].
 */
internal class KeptForUpdate(private val io: CoroutineDispatcher) {
    /** What to do with one mail: [keep] its record, and [letGo] of it once the mail is on screen again. */
    class Mail(val keep: () -> Unit, val letGo: () -> Unit)

    private val record = Mutex()

    /** The sends begun, each owning the record from then on. */
    @Volatile
    private var sends = 0

    fun sendBegins() {
        sends++
    }

    suspend fun <T> writing(block: () -> T): T = withContext(io) { record.withLock { block() } }

    /** For each stop of every request, keeps the mail [written] answers with, null for none, until its end. */
    suspend fun follow(written: suspend () -> Mail?) {
        while (true) {
            RequestStop.stopped.first { it }
            val mail = written()
            val seen = sends
            // A composer closed meanwhile leaves it kept.
            if (mail != null) withContext(NonCancellable) { writing { if (sends == seen) mail.keep() } }
            RequestStop.awaitLifted()
            if (mail != null) withContext(NonCancellable) { writing { if (sends == seen) mail.letGo() } }
        }
    }
}
