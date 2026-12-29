package org.ntust.app.tigerduck.ui.screen.mail

import org.ntust.app.tigerduck.mail.model.MailAttachment
import org.ntust.app.tigerduck.mail.store.HeldSendStore
import java.io.File
import java.io.InputStream

/** A file to send: picked on this device, or carried over from the mail being forwarded or the draft. */
class ComposeAttachment(
    val id: String,
    val fileName: String,
    val contentType: String,
    val sizeBytes: Long,
    val source: Source,
) {
    /** [Local]'s [sizeBytes] is the raw (decoded) file size -- base64 growth still applies when
     *  sizing the outgoing mail. [Original]'s [sizeBytes] is the *encoded* octet count IMAP
     *  already reported for the original mail's attachment (spec's BODYSTRUCTURE size) -- it must
     *  never be grown again. */
    sealed interface Source {
        /** [kept] is the copy [open] reads when it is one kept for a held send ([HeldSendStore]). */
        class Local(val kept: File?, val open: () -> InputStream) : Source {
            constructor(open: () -> InputStream) : this(null, open)
        }
        data class Original(val folder: String, val uid: Long, val partId: String) : Source
    }
}

/** This file of mail [uid] in [folder], as one a forward or a reopened draft carries over. */
internal fun MailAttachment.carried(folder: String, uid: Long) =
    ComposeAttachment("orig-$partId", fileName, contentType, sizeBytes, ComposeAttachment.Source.Original(folder, uid, partId))
