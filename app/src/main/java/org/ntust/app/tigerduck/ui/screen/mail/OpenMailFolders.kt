package org.ntust.app.tigerduck.ui.screen.mail

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.mail.MailAccount
import org.ntust.app.tigerduck.mail.MailError
import org.ntust.app.tigerduck.mail.SchoolMailRepository
import org.ntust.app.tigerduck.mail.readsRealMail
import org.ntust.app.tigerduck.mail.imap.SpecialFolder
import org.ntust.app.tigerduck.mail.notify.MailNotifier
import org.ntust.app.tigerduck.shared.account.SignIn

/**
 * The open mail's folders ([SchoolMailMessageViewModel.UiState.folders]): what kind of folder
 * [folder] is, and where its mail can be moved. The phone's at once ([fromPhone]), and the server's
 * once the mail is in hand ([fromServer]), never ahead of it: a mail the phone has whole opens with
 * no network, as Thunderbird opens a downloaded mail from its local store before it asks the server
 * anything. A folder list that cannot be had leaves the menu with the phone's, or with nowhere to
 * move the mail, and the mail itself as it is.
 */
internal class OpenMailFolders(
    private val scope: CoroutineScope,
    private val repository: SchoolMailRepository,
    private val account: MailAccount,
    private val notifier: MailNotifier,
    private val folder: String,
    private val uid: Long,
    private val state: MutableStateFlow<SchoolMailMessageViewModel.UiState>,
) {
    // Main thread: whether this mail's notification has been taken down ([cancelNotification]).
    private var notificationCanceled = false

    /** The folders the last LIST left on the phone, with no request, while [signIn] stands. */
    suspend fun fromPhone(signIn: SignIn) {
        repository.storedFolders()?.takeIf { signIn.isCurrent }?.let { folders -> state.update { it.copy(folders = folders) } }
    }

    /**
     * The server's folders, asked ahead of the background download as the mail was, once the mail is
     * on screen, for [signIn], the sign-in it was read under: one that answers after it ended is
     * nobody's, and so is its failure. A rejected password still reaches the account (spec §7.4).
     */
    fun fromServer(signIn: SignIn) {
        scope.launch {
            try {
                val folders = repository.ahead { repository.folders { signIn.isCurrent } }
                if (!signIn.isCurrent) return@launch
                state.update { it.copy(folders = folders) }
                // Known for an inbox mail only now, when neither the phone nor its name said: its notification goes now.
                cancelNotification(signIn)
            } catch (e: MailError) {
                if (e is MailError.AuthFailed) account.onAuthFailure(signIn)
            }
        }
    }

    /**
     * Takes down the mail's notification, once, once its folder is known to be the inbox.
     * Notification ids are derived from the UID alone, and only the inbox ever posts one. A UID is
     * unique only within its folder, so canceling from anywhere else would clear the notification of
     * a different, unread inbox mail that happens to share the number -- reachable from Sent directly,
     * and one tap away in All mail.
     */
    fun cancelNotification(signIn: SignIn) {
        // Only for the real account's mail it was read for: a demo mail's UID names a real one's notification too.
        if (notificationCanceled || state.value.folderKind != SpecialFolder.INBOX || !account.readsRealMail(signIn)) return
        notificationCanceled = true
        notifier.cancelMessage(uid)
    }

    /** Every folder but the mail's own, the special ones first, as the folders on hand have them. */
    fun moveTargets(): List<String> {
        val folders = state.value.folders ?: return emptyList()
        return (SpecialFolder.entries.mapNotNull { folders.nameOf(it) } + folders.others).filter { it != folder }
    }
}
