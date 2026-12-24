package org.ntust.app.tigerduck.ui.screen.mail

import org.ntust.app.tigerduck.mail.MailError
import org.ntust.app.tigerduck.mail.SearchOutcome
import org.ntust.app.tigerduck.mail.imap.FolderSelection
import org.ntust.app.tigerduck.mail.model.MailPage
import org.ntust.app.tigerduck.mail.model.MailRow
import java.time.Instant

/**
 * What [readFolderPages] got: the pages of the folders that answered, and the [failure] to report.
 * [connectionLost] is the lost connection that ended the read, if one did, and [lost] the folder it
 * took and those never asked after it: all that asking again may bring (#883).
 */
internal class FolderPages(
    val pages: List<Pair<String, MailPage>>,
    val failure: MailError?,
    val lost: List<String> = emptyList(),
    val connectionLost: MailError.Network? = null,
)

/**
 * [read] for each of [folders] in turn. A folder that fails leaves the others' pages, since its
 * own folder can be slow or broken while the rest are fine. An error for which [endsAll] holds (a
 * rejected password, a lost connection, an untrusted certificate) stops at that folder, as every
 * one after it would fail the same way, and is the failure reported -- but for a lost connection,
 * which another folder's answer goes before, since it stands whatever the network does. One for
 * which [isDropped] holds -- a request let go unsent, an account that has left -- ends the whole
 * read by rethrowing.
 */
internal suspend fun readFolderPages(
    folders: List<String>,
    isDropped: (MailError) -> Boolean,
    endsAll: (MailError) -> Boolean,
    read: suspend (String) -> MailPage,
): FolderPages {
    val pages = mutableListOf<Pair<String, MailPage>>()
    var failure: MailError? = null
    for ((i, folder) in folders.withIndex()) {
        try {
            pages += folder to read(folder)
        } catch (e: MailError) {
            if (isDropped(e)) throw e
            if (e is MailError.Network) return FolderPages(pages, failure ?: e, folders.drop(i), e)
            if (failure == null || endsAll(e)) failure = e
            if (endsAll(e)) break
        }
    }
    return FolderPages(pages, failure)
}

/** The newest pages of [folders] over the tries of one load: a later try asks only for the ones the network took (#883). */
internal class FirstPageReads(val folders: List<String>) {
    /** The folders with no page yet. */
    val left = folders.toMutableSet()
    private var toAsk = folders
    private var answer: MailError? = null

    /** [readFolderPages] of the folders still to ask. The failure is an earlier try's answer for as long as no graver one comes. */
    suspend fun read(isDropped: (MailError) -> Boolean, read: suspend (String) -> MailPage): FolderPages {
        val got = readFolderPages(toAsk, isDropped, ::endsServerSearch, read)
        toAsk = got.lost
        left -= got.pages.map { it.first }.toSet()
        got.failure?.takeIf { it !is MailError.Network && (answer == null || endsServerSearch(it)) }?.let { answer = it }
        return FolderPages(got.pages, answer ?: got.failure, got.lost, got.connectionLost)
    }
}

/**
 * [page], an older page of [folder], merged into [rows]: every row it lists wins, and a row of
 * [folder] inside the page's UID range that it does not list was read, moved or deleted
 * elsewhere and goes. Rows outside that range, and every other folder's, stay.
 *
 * The range overlaps rows already listed whenever mail below the cursor was expunged, as the
 * sequence numbers it was taken from have shifted down since. A single folder's order is the
 * server's, UID descending, which re-sorting keeps.
 */
internal fun mergeOlderPage(rows: List<MailRow>, folder: String, page: MailPage): List<MailRow> {
    val window = page.windowUids
        ?: page.messages.takeIf { it.isNotEmpty() }?.let { m -> m.minOf { it.uid }..m.maxOf { it.uid } }
    val kept = if (window == null) rows else rows.filterNot { it.folder == folder && it.uid in window }
    val fresh = page.messages.map { MailRow(folder, it, page.uidValidity) }
    val freshKeys = fresh.mapTo(HashSet()) { it.key }
    return kept.filterNot { it.key in freshKeys } + fresh
}

internal fun cursorsOf(pages: List<Pair<String, MailPage>>): Map<String, Int> =
    pages.mapNotNull { (folder, page) -> page.nextBeforeSeq?.let { folder to it } }.toMap()

/** A failure after which a search stops asking the server for the folders still to go. */
internal fun endsServerSearch(error: MailError): Boolean =
    error is MailError.AuthFailed || error is MailError.Network || error is MailError.Certificate

internal fun rowsOf(selection: FolderSelection, pages: List<Pair<String, MailPage>>): List<MailRow> =
    ordered(selection, pages.flatMap { (folder, page) -> page.messages.map { MailRow(folder, it, page.uidValidity) } })

/**
 * A merged view is ordered by date, because the folders' UID spaces say nothing about each
 * other. A single folder is left exactly as the server returned it, so nothing about the
 * existing lists changes just because All mail exists.
 */
internal fun ordered(selection: FolderSelection, rows: List<MailRow>): List<MailRow> =
    if (selection is FolderSelection.AllMail) rows.sortedWith(NewestFirst) else rows

/** The date the card itself shows, then folder and UID so the merge order is stable. */
internal val NewestFirst: Comparator<MailRow> =
    compareByDescending<MailRow> { it.summary.sentAt ?: it.summary.receivedAt ?: Instant.MIN }
        .thenBy { it.folder }
        .thenByDescending { it.uid }

/** The UIDVALIDITY the outcome's matches were read under, or null where nothing said. */
internal val SearchOutcome.version: Long?
    get() = when (this) {
        is SearchOutcome.Server -> uidValidity
        is SearchOutcome.LoadedOnly -> uidValidity
    }
