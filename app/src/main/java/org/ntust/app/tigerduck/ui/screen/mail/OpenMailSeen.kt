package org.ntust.app.tigerduck.ui.screen.mail

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
 * the changes of [folder]'s [uid] made under [signIn], the sign-in the screen opened under, which
 * another student's sign-in ends. Each flag apart: a flag's mark never holds back the read state's.
 *
 * A [MailChange.Changed] -- the folder recreated, or a read-back that failed -- says nothing of
 * this mail's flags the phone could show, so the mail keeps what it shows and the list reads the
 * folder again.
 */
internal class OpenMailSeen(
    scope: CoroutineScope,
    repository: SchoolMailRepository,
    private val folder: String,
    private val uid: Long,
    private val signIn: SignIn,
    /** The message screen's state: each time the mail has loaded, a folder check that failed is asked again. */
    screen: Flow<SchoolMailMessageViewModel.UiState> = emptyFlow(),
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
     * Flag and Unflag are offered for (#860): false until known, and while it cannot be asked --
     * offline, it is asked again once the mail loads.
     */
    val canFlag: StateFlow<Boolean> = _canFlag.asStateFlow()

    // Main thread: set by the one collector below.
    private var flagKnown = false

    init {
        scope.launch {
            screen.map { it.content is SchoolMailMessageViewModel.Content.Ready }.distinctUntilChanged().filter { it }.collect {
                if (flagKnown) return@collect
                try {
                    _canFlag.value = repository.storesFlagged(folder)
                    flagKnown = true
                } catch (e: MailError) {
                    // Not known: asked again the next time the mail loads.
                }
            }
        }
        scope.launch {
            repository.changes.collect { change ->
                if (change is MailChange.Marked && change.signIn == signIn && change.folder == folder && change.uid == uid) {
                    marks.getValue(change.flag).let { it.toldDuring = it.begun.get() }
                    show(change.flag, change.on)
                }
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
}
