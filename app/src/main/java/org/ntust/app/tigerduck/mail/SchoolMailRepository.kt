package org.ntust.app.tigerduck.mail

import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import org.ntust.app.tigerduck.mail.compose.DraftRecipients
import org.ntust.app.tigerduck.mail.compose.OutgoingMail
import org.ntust.app.tigerduck.mail.imap.MailSession
import org.ntust.app.tigerduck.mail.imap.ResolvedFolders
import org.ntust.app.tigerduck.mail.index.MailIndexProgress
import org.ntust.app.tigerduck.mail.model.FolderStatus
import org.ntust.app.tigerduck.mail.model.MailAddress
import org.ntust.app.tigerduck.mail.model.MailBody
import org.ntust.app.tigerduck.mail.model.MailFlags
import org.ntust.app.tigerduck.mail.model.MailPage
import org.ntust.app.tigerduck.mail.model.MailRow
import org.ntust.app.tigerduck.mail.model.MailSummary
import org.ntust.app.tigerduck.mail.smtp.SentCopy
import org.ntust.app.tigerduck.shared.account.SignIn
import java.io.OutputStream

sealed interface SearchOutcome {
    val messages: List<MailSummary>

    /**
     * The newest page of the matches the search index found, as the server has them now, and
     * [remaining]: the UIDs of every match not fetched yet, newest first, for
     * [SchoolMailRepository.searchPage] to fetch as the list scrolls.
     */
    data class Server(
        override val messages: List<MailSummary>,
        val remaining: List<Long> = emptyList(),
        /** The folder's UIDVALIDITY the matches were found under, which [remaining] only means anything in; null where unknown. */
        val uidValidity: Long? = null,
        /**
         * Whether the index held every mail of the folder when it was searched. False while the
         * first download is still bringing the older mail in: the search may have missed some.
         */
        val complete: Boolean = true,
    ) : SearchOutcome
    /**
     * The demo mailbox, which has no index; these are matches among the folder's newest page, with
     * [uidValidity] the page was read under (null where unknown). The list page substitutes the
     * rows it has loaded, pages back included, where they were read under the same UIDVALIDITY.
     */
    data class LoadedOnly(override val messages: List<MailSummary>, val uidValidity: Long? = null) : SearchOutcome
}

/**
 * A page of the matches a search left to fetch ([SearchOutcome.Server.remaining]), with the
 * folder's UIDVALIDITY it was read under: once that differs from the search's own, the folder was
 * recreated and the UIDs name other mail. Null where unknown.
 */
data class SearchPage(val uidValidity: Long?, val messages: List<MailSummary>)

/**
 * What a write through the repository did to a folder, for a screen that keeps a list of that
 * folder while the write is made on another: the mail list stays as it was on the way back from
 * a mail rather than fetching its page again, so this is how a mail read, moved or deleted there
 * reaches it (see [SchoolMailRepository.changes]).
 */
sealed interface MailChange {
    val folder: String

    /**
     * The sign-in the write was made under, read before it went out: a write can end after another
     * student signed in over the one who made it, and its folder and UID then name a mail of
     * theirs. A list takes only the changes of the account it loaded for.
     */
    val signIn: SignIn

    /** [flag] of the mail [uid] is now [on], which [applyTo] puts on a row of it. */
    sealed interface Marked : MailChange {
        val uid: Long
        val flag: MarkFlag
        val on: Boolean

        fun applyTo(summary: MailSummary): MailSummary = flag.set(summary, on)
    }

    /** The mail's read flag is now [seen]. */
    data class Seen(override val folder: String, override val uid: Long, val seen: Boolean, override val signIn: SignIn) : Marked {
        override val flag get() = MarkFlag.SEEN
        override val on get() = seen
    }

    /** The mail's `\Flagged` is now [flagged] (#860). */
    data class Flagged(override val folder: String, override val uid: Long, val flagged: Boolean, override val signIn: SignIn) : Marked {
        override val flag get() = MarkFlag.FLAGGED
        override val on get() = flagged
    }

    /** The mail left [folder]: moved elsewhere, deleted, or a draft discarded. */
    data class Removed(override val folder: String, val uid: Long, override val signIn: SignIn) : MailChange

    /**
     * The server refused marks of [uids] made on the phone earlier, which stood there until now. What
     * the server holds of them was told just before ([Marked], or [Changed] where it could not be
     * read); this says why, for the usual error. Not told of a mail marked again since.
     */
    data class Refused(override val folder: String, val uids: Set<Long>, override val signIn: SignIn) : MailChange {
        val error: MailError get() = MailError.Protocol("mark refused by the server")
    }

    /**
     * [folder] holds mail the repository cannot describe without a fetch -- one moved in, a sent
     * copy filed, a draft saved -- or was found recreated on the server and its cache dropped.
     * A list of it has to show the server's page again.
     */
    data class Changed(override val folder: String, override val signIn: SignIn) : MailChange
}

/**
 * How a search reads mail that is already loaded, where the server's own SEARCH is not available:
 * the subject and the sender's name and address, case-insensitively.
 */
internal fun matchesLoadedMail(s: MailSummary, q: String) =
    q.isNotEmpty() && (s.subject.contains(q, true) || s.from?.address?.contains(q, true) == true || s.from?.name?.contains(q, true) == true)

interface SchoolMailRepository {
    /** The server's folders, resolved once per sign-in; [stillWanted] as on [loadPage], for the LIST a first call sends. */
    suspend fun folders(stillWanted: () -> Boolean = { true }): ResolvedFolders

    /**
     * The signed-in account's folders as the phone has them, with no request: [folders]' answer
     * when it has one, else the last LIST of this account kept on disk, which outlives the
     * process. Null when there is none, or when what is kept is another account's: a screen then
     * waits for [folders].
     */
    suspend fun storedFolders(): ResolvedFolders?

    /** The folder's last saved page, read from disk on the IO dispatcher. */
    suspend fun cachedPage(folder: String): MailPage?

    /**
     * Forgets [folder]'s cached page while it is still the one of the mailbox generation
     * [obsoleteValidity]: the folder was found recreated on the server -- an older page, or a page
     * of search results, came back under another UIDVALIDITY than the list's -- so that page names
     * mail that no longer exists and must not be painted again before a first page replaces it. A
     * page already cached under the new generation, by a refresh that then failed on another
     * folder, is left alone: it is the only offline copy of the new mailbox. Nothing to forget for
     * the demo mailbox.
     */
    suspend fun dropCachedPage(folder: String, obsoleteValidity: Long)
    /**
     * @param background true for a warm nobody asked for. Such a call never shortens a cached
     *   page it did not improve on -- see [MailRepository.loadPage].
     * @param stillWanted asked with the session held, right before the command goes out, and
     *   again nowhere else: a request can wait behind another on the one connection, and the
     *   account or the view that asked may be gone by the time it is its turn. Answering false
     *   ends the call with [MailError.Abandoned] and nothing sent -- so a request of a batch that
     *   outlived its account never runs under the next one's credentials, and an answer that
     *   comes back was asked for by whoever is signed in when it was sent.
     */
    suspend fun loadPage(
        folder: String,
        beforeSeq: Int?,
        limit: Int = MailRepository.PAGE_SIZE,
        background: Boolean = false,
        stillWanted: () -> Boolean = { true },
    ): MailPage

    /** The inbox's STATUS; [stillWanted] as on [loadPage]. */
    suspend fun inboxStatus(stillWanted: () -> Boolean = { true }): FolderStatus

    /**
     * [folder]'s STATUS: the cheapest way to ask the server whether a folder is as the page last
     * saw it. [stillWanted] as on [loadPage].
     */
    suspend fun status(folder: String, stillWanted: () -> Boolean = { true }): FolderStatus
    suspend fun refreshFlags(folder: String, uids: List<Long>): Map<Long, MailFlags>
    /**
     * Runs [block] with its requests ahead of every other one's, the background download's batches
     * included: see [SessionHolder.ahead]. For what the user is waiting on, and nothing longer.
     */
    suspend fun <T> ahead(block: suspend () -> T): T = block()

    /**
     * The mail's summary, from the phone or the server, read under [signIn] (the current sign-in when
     * null): once it has ended nothing is read and [MailError.Abandoned] is thrown, so a reader of the
     * student who left never gets the next one's mail under the same folder and UID.
     */
    suspend fun summary(folder: String, uid: Long, signIn: SignIn? = null): MailSummary? = row(folder, uid, signIn)?.summary

    /** [summary] with the UIDVALIDITY it was read under: the cached page's, or the server's as it answered. */
    suspend fun row(folder: String, uid: Long, signIn: SignIn? = null): MailRow?

    /** As [summary]'s, cache-first, and kept on the phone only while [signIn] still stands. */
    suspend fun body(folder: String, uid: Long, signIn: SignIn? = null): MailBody

    /** [uid] alone, for the student signed in now, by [setSeen]'s batch, under the version the phone read it in. */
    suspend fun setSeen(folder: String, uid: Long, seen: Boolean) = mark(folder, uid, MarkFlag.SEEN, seen)

    /** [setSeen] of one mail for any [flag]: [mark] for the student signed in now. */
    suspend fun mark(folder: String, uid: Long, flag: MarkFlag, on: Boolean)

    /**
     * Marks [uids] of [folder] read or unread for the student of [signIn], the sign-in the caller
     * read the mail under, as Thunderbird for Android marks them (#840): on the phone at once --
     * the cache, the search index and the lists ([changes]) -- with no network, and queued for the
     * server, which takes it in `UID STORE`s of at most [MailRepository.SEEN_STORE_UIDS] mail
     * whenever a connection is there ([sendPendingSeen]). Nothing the server says later fails it:
     * a change it cannot take is dropped, and the lists read its mail's flags or the folder again.
     * Once another student has signed in, nothing changes and [MailError.Abandoned] is thrown,
     * since the folder and UIDs would name mail of theirs; nor does a queued change ever go out as
     * anyone but its own student. [uidValidity] as on [move]: once the server's folder has another,
     * the queued change is dropped unsent and the folder's list is told to read it again; one
     * older than the newest the phone knows changes nothing, tells the list so, and throws
     * [MailError.FolderChanged]. A change of a folder the phone knows no version of cannot be
     * queued: it goes to the server at once, as before, and changes the phone only once it has
     * landed, throwing whatever stopped it. Marks land on the phone in the order they were made.
     */
    suspend fun setSeen(signIn: SignIn, folder: String, uidValidity: Long?, uids: List<Long>, seen: Boolean) =
        mark(signIn, folder, uidValidity, uids, MarkFlag.SEEN, seen)

    /**
     * [setSeen] for any [flag]: `\Flagged` goes the same way as read and unread (#860), on the phone
     * at once and through the same queue to the server, each flag of a mail queued apart.
     */
    suspend fun mark(signIn: SignIn, folder: String, uidValidity: Long?, uids: List<Long>, flag: MarkFlag, on: Boolean)

    /** Flags or unflags one mail for the student signed in now ([mark]). */
    suspend fun setFlagged(folder: String, uid: Long, flagged: Boolean) = mark(folder, uid, MarkFlag.FLAGGED, flagged)

    /**
     * Whether [folder] keeps `\Flagged` (its PERMANENTFLAGS name it, or `\*`), which Flag and
     * Unflag are offered only for, as on the iPhone. Asked of the server once per folder and
     * sign-in; the demo mailbox keeps every flag. Throws whatever stopped the question.
     */
    suspend fun storesFlagged(folder: String): Boolean

    /**
     * Sends the read changes queued on the phone ([setSeen]) for the student signed in now, and
     * says whether some are left for a later try: the network or the server out of reach. None for
     * the demo mailbox, nor while a rejected password or certificate stops every request; those
     * wait for the next sign-in. Every request to the server sends them first anyway.
     */
    suspend fun sendPendingSeen(): Boolean = false

    /**
     * What a send of the queue on a connection of its own -- the background check's -- found the
     * server could not take ([drops]), for [owner]'s account: told to the lists, and a refused
     * STORE's mail read back into the phone's copy, as for a send of the repository's own.
     */
    suspend fun settlePendingSeen(owner: MailAccount.Snapshot, drops: PendingSeenDrops) = Unit

    /**
     * [stillWanted] as on [loadPage], for the COPY and STORE the move sends: a move confirmed for
     * one student that waited for the session while another signed in over them would otherwise
     * move a mail of theirs with the same UID.
     *
     * [uidValidity], null only when the caller has none, is the UIDVALIDITY [uid] was read under, checked
     * against the server's as the folder is selected for the write ([MailSession.move]): a folder
     * recreated since ends the call with [MailError.FolderChanged] and nothing sent, even when the
     * cache has been replaced by a page of the new folder meanwhile, which the cache's own check
     * would let through.
     */
    suspend fun move(folder: String, uid: Long, target: String, uidValidity: Long?, stillWanted: () -> Boolean = { true })

    /** [stillWanted] as on [move], for the LIST and CREATE a missing trash costs. */
    suspend fun deletesPermanently(folder: String, stillWanted: () -> Boolean = { true }): Boolean

    /** [uidValidity] and [stillWanted] as on [move]. */
    suspend fun delete(folder: String, uid: Long, uidValidity: Long?, stillWanted: () -> Boolean = { true })

    /**
     * The mail of [folder] whose sender, subject or text holds [query], found in the search index
     * on this phone: the school's server cannot search in Chinese. Mail come in since the index
     * last caught up is added first, the newest few. [stillWanted] as on [loadPage].
     */
    suspend fun search(folder: String, query: String, stillWanted: () -> Boolean = { true }): SearchOutcome

    /**
     * Downloads into the search index every mail it lacks, in every folder, Inbox and Sent first;
     * nothing within [MailRepository.INDEX_RESYNC_MS] of a download that got through. Long: the
     * first run fetches the text of the whole mailbox. [stillWanted] as on [loadPage].
     */
    suspend fun updateSearchIndex(stillWanted: () -> Boolean = { true })

    /** How far [updateSearchIndex] has come while it downloads; null otherwise. */
    val searchIndexProgress: StateFlow<MailIndexProgress?>

    /**
     * The folders whose every mail [updateSearchIndex] has downloaded, as it last found them; one
     * a search since found lacking mail is not. A search of them misses nothing.
     */
    val searchIndexWhole: StateFlow<Set<String>>

    /** The disk the mail downloaded for search and the list takes on the phone, in bytes. */
    suspend fun searchIndexBytes(): Long

    /**
     * Every mail of the signed-in account on the phone: what [updateSearchIndex] downloaded, in
     * every folder, which belongs to one account. The compose screen suggests recipients from it
     * (`RecipientSuggestions`); none once the account has signed out, and none of an account
     * another student signed in over.
     */
    suspend fun correspondence(): List<MailSummary>

    /**
     * Deletes the mail downloaded for search and the list, stopping any download under way. The
     * mail screen downloads it again when it is next opened.
     */
    suspend fun deleteSearchIndex()

    /**
     * The summaries of [uids], matches [search] left in [SearchOutcome.Server.remaining]; mail gone
     * since is left out. [stillWanted] as on [loadPage].
     */
    suspend fun searchPage(folder: String, uids: List<Long>, stillWanted: () -> Boolean = { true }): SearchPage

    /** Cache-first like [body], so revisiting a mail's source never re-downloads it; read under [signIn] as [body] is. */
    suspend fun rawSource(folder: String, uid: Long, signIn: SignIn? = null): String

    /**
     * Who draft [uid] is to, asked of the server each time: a [MailSummary] has no Bcc and leaves
     * out what it cannot read, and a draft saved over this one would lose both. Read under
     * [signIn] as [body] is.
     */
    suspend fun draftRecipients(folder: String, uid: Long, signIn: SignIn? = null): DraftRecipients

    /** [uidValidity] ([MailBody.uidValidity]), unless null, must still be the folder's: under another the UID names another mail, and nothing is written. */
    suspend fun writeAttachment(folder: String, uid: Long, partId: String, out: OutputStream, uidValidity: Long?)
    /**
     * Sends [mail]. Throws only when the mail did not go out; what became of the student's own
     * copy of it comes back as [SentCopy] instead, because by then the mail is already delivered
     * and there is nothing to fail.
     */
    suspend fun send(mail: OutgoingMail, answered: Pair<String, Long>?): SentCopy

    /**
     * Stores [mail] as a draft in place of [replacingUid]. [uidValidity] is the one that UID was
     * read under ([DraftRecipients.uidValidity]): in a drafts folder made anew since, the UID names
     * another draft, so nothing is removed, and the save still stands. [stillWanted] as on [move], for each write of it.
     */
    suspend fun saveDraft(mail: OutgoingMail, replacingUid: Long?, uidValidity: Long?, stillWanted: () -> Boolean = { true })

    /** Permanently removes a draft after it was sent from the compose screen; [uidValidity] and [stillWanted] as on [move]. */
    suspend fun discardDraft(uid: Long, uidValidity: Long?, stillWanted: () -> Boolean = { true })
    fun selfAddress(): MailAddress
    fun release()

    /** The mail screen became active again: cancels a pending idle close so the connection isn't dropped mid-visit. No-op in demo mode. */
    fun acquire()

    /**
     * Downloads mail for search now, as a pull to refresh asks: past the wait after a whole
     * download that [acquire] keeps to, and without waiting for the background run's retry. No
     * second one while one is under way, nor in demo mode or after a rejected password.
     */
    fun downloadNow()

    /**
     * Every write made through the repository, as it lands: what the message and compose screens
     * do to a mail reaches the list that stays behind them, the way the iPhone's list is told
     * (`markSeenLocally` / `removeLocally` there). Only for a write that succeeded, a read change
     * once it is on the phone ([setSeen]), and only to whoever is collecting at the time --
     * nothing is replayed to a list that loads afresh anyway.
     */
    val changes: SharedFlow<MailChange>
}
