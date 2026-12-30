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
        /** [uidValidity]: what the mail's [uid] was read under; under another it names another mail, whose file this is not. */
        data class Original(val folder: String, val uid: Long, val partId: String, val uidValidity: Long) : Source
    }

    /** How a held send keeps this file: a copy of a picked one, the place of one still in its mail. */
    fun toKeep(): HeldSendStore.Keep = when (source) {
        is Source.Local -> HeldSendStore.Keep(id, fileName, contentType, sizeBytes, open = source.open, stored = source.kept)
        is Source.Original ->
            HeldSendStore.Keep(id, fileName, contentType, sizeBytes,
                original = HeldSendStore.Original(source.folder, source.uid, source.partId, source.uidValidity))
    }

    companion object {
        /** A file of a kept mail opened again, or null when neither its copy nor its place is known. */
        fun ofKept(kept: HeldSendStore.Attachment): ComposeAttachment? {
            val source = when {
                kept.copy != null -> kept.copy.let { copy -> Source.Local(copy) { copy.inputStream() } }
                kept.original != null -> kept.original.run { Source.Original(folder, uid, partId, uidValidity) }
                else -> return null
            }
            return ComposeAttachment(kept.id, kept.fileName, kept.contentType, kept.sizeBytes, source)
        }
    }
}

/** This file of mail [uid] in [folder], read under [uidValidity], as one a forward or a reopened draft carries over. */
internal fun MailAttachment.carried(folder: String, uid: Long, uidValidity: Long) =
    ComposeAttachment("orig-$partId", fileName, contentType, sizeBytes, ComposeAttachment.Source.Original(folder, uid, partId, uidValidity))
