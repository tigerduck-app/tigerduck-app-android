package org.ntust.app.tigerduck.ui.screen.mail

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.shared.RequestStop

/**
 * Keeps a mail being written while an update is required (#611) or the app is off the screen, where the
 * system may end it, beside the composer's sends, which
 * keep theirs under the same id: every write of that record goes through [writing], one at a time,
 * and a send begun since such a spell's record was asked for owns it, so the spell neither writes over it
 * nor takes it away. Called on the main thread; the records are written on [io].
 */
internal class KeptWhileAway(private val io: CoroutineDispatcher) {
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

    private val away = MutableStateFlow(0)
    private var timesAway = 0

    /** The spell the mail is out of reach in: one off the screen by its number, 0 a stop of every request, null neither. */
    private val spells = combine(RequestStop.stopped, away) { stopped, off -> if (off > 0) off else 0.takeIf { stopped } }

    val isAway: Boolean get() = RequestStop.isStopped || away.value > 0

    /** The composer's screen left the foreground, or [cameBack] to it. */
    fun left() {
        away.value = ++timesAway
    }

    fun cameBack() {
        away.value = 0
    }

    /** For each spell, keeps the mail [written] answers with, null for none, until its end. */
    suspend fun follow(written: suspend () -> Mail?) {
        while (true) {
            val spell = spells.first { it != null }
            val mail = written()
            val seen = sends
            // A composer closed meanwhile leaves it kept.
            if (mail != null) withContext(NonCancellable) { writing { if (sends == seen) mail.keep() } }
            spells.first { it != spell }
            if (mail != null) withContext(NonCancellable) { writing { if (sends == seen) mail.letGo() } }
        }
    }
}
