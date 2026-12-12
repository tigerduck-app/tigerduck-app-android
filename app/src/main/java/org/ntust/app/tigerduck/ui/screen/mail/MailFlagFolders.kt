package org.ntust.app.tigerduck.ui.screen.mail

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.mail.MailError
import org.ntust.app.tigerduck.mail.SchoolMailRepository
import org.ntust.app.tigerduck.shared.account.SignIn

/**
 * Which folders of the mail list keep `\Flagged`, so Flag and Unflag are offered on their rows only
 * (#860), as the iPhone's list asks `MailFlagStorageCheck`: each folder rows are shown from is asked
 * of the repository ([SchoolMailRepository.storesFlagged]) once per sign-in. One whose question
 * failed -- offline -- is asked again once the list has fetched from the server again ([shown]'s
 * time). Only answers of the student signed in now count; another student's sign-in starts over.
 *
 * [shown] is the folders of the rows on screen, with when the list last fetched them. [keep] is
 * handed the folders known to keep `\Flagged` each time they change; a folder not known yet, or that
 * keeps none, is left out.
 */
internal class MailFlagFolders(
    private val scope: CoroutineScope,
    private val repository: SchoolMailRepository,
    private val signIn: () -> SignIn,
    shown: Flow<Pair<Set<String>, Long>>,
    private val keep: (Set<String>) -> Unit,
) {
    // Main thread only: [shown] is collected and every answer lands on [scope]'s dispatcher.
    private var askedFor: SignIn? = null
    private val asked = HashSet<String>()
    private var keeping = emptySet<String>()

    init {
        scope.launch {
            shown.distinctUntilChanged().collect { (folders, _) ->
                val now = signIn()
                if (now != askedFor) {
                    askedFor = now
                    asked.clear()
                    if (keeping.isNotEmpty()) keep(emptySet<String>().also { keeping = it })
                }
                folders.filter { it !in asked }.forEach { ask(now, it) }
            }
        }
    }

    private fun ask(now: SignIn, folder: String) {
        asked += folder
        scope.launch {
            val keeps = try {
                repository.storesFlagged(folder)
            } catch (e: MailError) {
                if (askedFor == now) asked -= folder
                return@launch
            }
            if (keeps && askedFor == now && now.isCurrent) keep((keeping + folder).also { keeping = it })
        }
    }
}
