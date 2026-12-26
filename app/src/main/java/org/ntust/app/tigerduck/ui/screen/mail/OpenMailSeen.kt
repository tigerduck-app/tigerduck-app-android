package org.ntust.app.tigerduck.ui.screen.mail

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.mail.MailChange
import org.ntust.app.tigerduck.mail.MailError
import org.ntust.app.tigerduck.mail.MarkFlag
import org.ntust.app.tigerduck.mail.SchoolMailRepository
import org.ntust.app.tigerduck.shared.account.SignIn
import java.util.concurrent.atomic.AtomicLong

/**
 * The open mail's read state, and since #860 its flag, as the repository settles them (#840). A
 * mark made on the message screen shows at once; one the server refuses later is read back and told
 * as a [MailChange.Marked], which reaches the open mail here too, not only the list behind it. Only
 * the changes of [folder]'s [uid] made under [signIn], the sign-in the screen reads the mail under:
 * the one it opened under, or the same student's next after a password typed again; another
 * student's sign-in ends it. Each flag apart: a flag's mark never holds back the read state's.
 *
 * A [MailChange.Changed] -- the folder recreated, or a read-back that failed -- says nothing of
 * this mail's flags the phone could show, so the mail keeps what it shows and the list reads the
 * folder again.
 */
internal class OpenMailSeen(
    scope: CoroutineScope,
    private val repository: SchoolMailRepository,
    private val folder: String,
    private val uid: Long,
    /** The sign-in the open mail is read under now ([OpenMailReader.signIn]), asked as each change is told. */
    private val signIn: () -> SignIn,
    /** The message screen's state: each time the mail has loaded, a folder check that failed is asked again. */
    screen: Flow<SchoolMailMessageViewModel.UiState> = emptyFlow(),
    /** A mark of the open mail that the server refused, its flag told just before. */
    private val refused: (MailError) -> Unit = {},
    private val show: (flag: MarkFlag, on: Boolean) -> Unit,
) {
    // Per flag: each mark begun here, numbered; and the newest of them a change of the mail was told during.
    private class Marks {
        val begun = AtomicLong()
        @Volatile var toldDuring = 0L
    }

    private val marks = MarkFlag.entries.associateWith { Marks() }

    private val _canFlag = MutableStateFlow(false)

    /**
     * Whether the open mail's folder keeps `\Flagged` ([SchoolMailRepository.storesFlagged]), which
     * Flag and Unflag are offered for (#860): false until known, and while it cannot be asked
     * ([askCanFlag]).
     */
    val canFlag: StateFlow<Boolean> = _canFlag.asStateFlow()

    // Main thread: set by the one collector below, [askCanFlag].
    private var flagKnown = false

    init {
        scope.launch {
            screen.map { it.content is SchoolMailMessageViewModel.Content.Ready }.distinctUntilChanged().filter { it }.collectLatest {
                askCanFlag()
            }
        }
        scope.launch {
            repository.changes.collect { change ->
                if (change is MailChange.Refused && change.signIn == signIn() && change.folder == folder && uid in change.uids) refused(change.error)
                if (change is MailChange.Marked && change.signIn == signIn() && change.folder == folder && change.uid == uid) {
                    marks.getValue(change.flag).let { it.toldDuring = it.begun.get() }
                    show(change.flag, change.on)
                }
            }
        }
    }

    /**
     * Asks whether the folder keeps `\Flagged` until it is known: again and again, each wait twice
     * the last up to [FLAG_CHECK_MAX_WAIT_MS], while the server is out of reach or busy, as for a
     * mail the phone has opened offline. Another failure -- a rejected password or certificate, the
     * student gone -- is not tried again until the mail loads again.
     */
    private suspend fun askCanFlag() {
        var wait = FLAG_CHECK_FIRST_WAIT_MS
        while (!flagKnown) {
            try {
                _canFlag.value = repository.storesFlagged(folder)
                flagKnown = true
            } catch (e: MailError) {
                if (e !is MailError.Network && e !is MailError.ServerBusy) return
                delay(wait)
                wait = (wait * 2).coerceAtMost(FLAG_CHECK_MAX_WAIT_MS)
            }
        }
    }

    /**
     * Runs [write], a mark of the open mail with [flag] [on], and shows it once it returns, when it
     * is still the newest mark of that flag begun here and the repository has told the screen
     * nothing of that flag since it began. Otherwise what was told stands, a read-back included, and
     * so does a newer mark's: one that returns after a newer one never puts its own state back.
     */
    suspend fun mark(on: Boolean, flag: MarkFlag = MarkFlag.SEEN, write: suspend () -> Unit) {
        val of = marks.getValue(flag)
        val mark = of.begun.incrementAndGet()
        write()
        if (of.begun.get() == mark && of.toldDuring < mark) show(flag, on)
    }

    private companion object {
        const val FLAG_CHECK_FIRST_WAIT_MS = 15_000L
        const val FLAG_CHECK_MAX_WAIT_MS = 2 * 60_000L
    }
}
