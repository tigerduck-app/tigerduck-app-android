package org.ntust.app.tigerduck.ui.screen.mail

import org.ntust.app.tigerduck.mail.MailChange
import org.ntust.app.tigerduck.mail.model.MailPage

/**
 * This page, an older page of [folder], with those of [arrived] that are the folder's applied to
 * its rows: a flag as a write set it -- read, or since #860 flagged -- or a row a move or delete
 * took away. [arrived] is what came from the folder's own request on -- read by the server no
 * earlier than the page, and after it where the batch went on to other folders -- and the rest of
 * the list had them in place as they came (`SchoolMailListViewModel.apply`). Nothing from before
 * the request: the page has that, and perhaps a newer flag besides.
 */
internal fun MailPage.withArrived(folder: String, arrived: List<MailChange>): MailPage {
    var rows = messages
    for (change in arrived) {
        if (change.folder != folder) continue
        rows = when (change) {
            is MailChange.Marked -> rows.map { if (it.uid == change.uid) change.applyTo(it) else it }
            is MailChange.Removed -> rows.filterNot { it.uid == change.uid }
            is MailChange.Changed, is MailChange.Refused -> rows
        }
    }
    return if (rows === messages) this else copy(messages = rows)
}
