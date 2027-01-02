package org.ntust.app.tigerduck.ui.screen.mail

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.data.preferences.MailTextSizePreference
import org.ntust.app.tigerduck.di.IoDispatcher
import org.ntust.app.tigerduck.mail.MailAccount
import org.ntust.app.tigerduck.mail.MailError
import org.ntust.app.tigerduck.mail.MailSite
import org.ntust.app.tigerduck.mail.SchoolMailRepository
import org.ntust.app.tigerduck.mail.model.MailRow
import javax.inject.Inject

/** What the preview over a held card's menu has of the mail's body. */
internal sealed interface MailPeek {
    data object Loading : MailPeek
    class Shown(val mail: RenderedMail) : MailPeek
    /** The body will not parse; the mail's own page shows its source. */
    data object Unreadable : MailPeek
    class Failed(val error: MailError) : MailPeek
}

/** Reads a mail for the preview over its card's menu, which leaves it as it is: unread, its notification up. */
@OptIn(StartsAccountWork::class)
@HiltViewModel
class MailPeekViewModel @Inject constructor(
    private val repository: SchoolMailRepository,
    private val account: MailAccount,
    private val site: MailSite,
    @IoDispatcher private val io: CoroutineDispatcher,
    internal val textSize: MailTextSizePreference,
) : ViewModel() {
    internal val mailDomain: String get() = site.domain()

    internal suspend fun ownAddress(): String? = withContext(io) { account.ownAddress }

    /**
     * [row]'s body drawn on [theme], with no remote image and its links as text. The phone's stored copy costs no request;
     * without one the body is fetched, the one thing asked for, and kept for the mail's own page.
     */
    internal suspend fun read(row: MailRow, theme: MailHtmlTheme): MailPeek {
        val signIn = account.currentSignIn
        return try {
            val body = repository.ahead { repository.body(row.folder, row.uid, signIn) }
            // The folder was made anew since the list read it: the UID names another mail there.
            if (row.uidValidity != null && body.uidValidity != row.uidValidity) throw MailError.FolderChanged()
            val mail = withContext(io) {
                renderMail(row.summary, body, allowRemote = false, app = theme, chosen = null, mailDomain = mailDomain).withoutLinks()
            }
            if (!signIn.isCurrent) throw MailError.Abandoned()
            MailPeek.Shown(mail)
        } catch (_: MailError.Protocol) {
            MailPeek.Unreadable
        } catch (e: MailError) {
            if (e is MailError.AuthFailed) account.onAuthFailure(signIn)
            MailPeek.Failed(e)
        }
    }
}
