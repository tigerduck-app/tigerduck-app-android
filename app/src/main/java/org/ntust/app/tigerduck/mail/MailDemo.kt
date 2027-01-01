package org.ntust.app.tigerduck.mail

import android.content.Context
import androidx.core.os.ConfigurationCompat
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import dagger.hilt.android.qualifiers.ApplicationContext
import org.ntust.app.tigerduck.data.preferences.AppLanguageManager
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.demo.DemoDates
import org.ntust.app.tigerduck.mail.compose.DraftRecipients
import org.ntust.app.tigerduck.mail.compose.OutgoingMail
import org.ntust.app.tigerduck.mail.imap.ResolvedFolders
import org.ntust.app.tigerduck.mail.imap.SpecialFolder
import org.ntust.app.tigerduck.mail.model.MailAddress
import org.ntust.app.tigerduck.mail.model.MailAttachment
import org.ntust.app.tigerduck.mail.model.MailBody
import org.ntust.app.tigerduck.mail.model.MailFlags
import org.ntust.app.tigerduck.mail.model.MailPage
import org.ntust.app.tigerduck.mail.model.MailSummary
import org.ntust.app.tigerduck.shared.account.SignIn
import java.time.Instant
import java.time.OffsetDateTime
import javax.inject.Inject
import javax.inject.Singleton

/** [folder] is which of the demo mailbox's folders this lives in -- INBOX unless the fixture says otherwise. */
data class DemoMail(
    val summary: MailSummary,
    val body: MailBody,
    val folder: SpecialFolder = SpecialFolder.INBOX,
    /** The bytes of each attachment the fixture gave content to, by its part id; the rest download as a placeholder. */
    val attachmentBytes: Map<String, ByteArray> = emptyMap(),
    /** Whom a draft saved in the demo is Bcc'd to; [MailSummary] names no Bcc. */
    val bcc: List<MailAddress> = emptyList(),
)

/** The store-review mailbox from assets/demo.json's `mail` section. Never touches a socket. */
class DemoMailbox(
    val studentId: String?,
    val password: String?,
    val displayName: String?,
    val messages: List<DemoMail>,
) {
    fun matches(studentId: String, password: String): Boolean {
        val id = this.studentId?.trim()?.uppercase().orEmpty()
        val pw = this.password.orEmpty()
        return id.isNotEmpty() && pw.isNotEmpty() && studentId.trim().uppercase() == id && password == pw
    }

    companion object {
        val EMPTY = DemoMailbox(null, null, null, emptyList())
    }
}

/** Gson tree parsing, like DemoFixture: org.json is a stub under the JVM unit tests. */
object DemoMailFixture {
    fun parse(json: String, lang: String): DemoMailbox? {
        val root = JsonParser.parseString(json).asJsonObject
        val mail = root.get("mail")?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        val messages = mail.get("messages")?.takeIf { it.isJsonArray }?.asJsonArray
            ?.mapIndexedNotNull { i, el -> el.takeIf { it.isJsonObject }?.let { parseMessage(it.asJsonObject, i, lang) } }
            .orEmpty()
            .sortedByDescending { it.summary.sentAt }
        return DemoMailbox(
            // The mail demo ID matches the iOS plan (B99999999); the app-wide demo ID is only a fallback.
            studentId = (mail.get("studentId") ?: root.get("studentId"))?.takeIf { it.isJsonPrimitive }?.asString,
            password = mail.get("password")?.takeIf { it.isJsonPrimitive }?.asString,
            displayName = localized(mail, "displayName", lang).ifBlank { null },
            messages = messages,
        )
    }

    private fun parseMessage(o: JsonObject, index: Int, lang: String): DemoMail? {
        val fromObj = o.get("from")?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        val address = fromObj.get("address")?.asString ?: return null
        val attachmentBytes = mutableMapOf<String, ByteArray>()
        val attachments = o.get("attachments")?.takeIf { it.isJsonArray }?.asJsonArray?.mapIndexedNotNull { i, el ->
            val a = el.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapIndexedNotNull null
            val partId = "${i + 2}"
            a.get("base64")?.takeIf { it.isJsonPrimitive }?.asString
                ?.let { runCatching { java.util.Base64.getDecoder().decode(it) }.getOrNull() }
                ?.let { attachmentBytes[partId] = it }
            MailAttachment(
                partId = partId,
                fileName = localized(a, "name", lang).ifBlank { return@mapIndexedNotNull null },
                contentType = a.get("type")?.asString ?: "application/octet-stream",
                sizeBytes = a.get("size")?.asLong ?: 0L,
                contentId = null,
            )
        }.orEmpty()
        val sentAt = o.get("date")?.asString?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() }
        val folder = parseFolder(o)
        val summary = MailSummary(
            uid = 1_000L + index,
            from = MailAddress(localized(fromObj, "name", lang).ifBlank { null }, address),
            replyTo = emptyList(), to = parseAddresses(o, "to", lang), cc = parseAddresses(o, "cc", lang),
            subject = localized(o, "subject", lang),
            sentAt = sentAt, receivedAt = sentAt,
            // A Drafts-folder entry is flagged \Draft the same way a real IMAP append would be.
            flags = MailFlags.NONE.copy(seen = o.get("seen")?.asBoolean ?: false, draft = folder == SpecialFolder.DRAFTS),
            sizeBytes = 2_048, hasAttachments = attachments.isNotEmpty(),
            messageId = "<demo-$index@${MailServerConfig.DOMAIN}>", inReplyTo = null, references = null,
        )
        val body = MailBody(
            html = localized(o, "html", lang).ifBlank { null },
            plain = localized(o, "plain", lang).ifBlank { null },
            attachments = attachments,
            inlineImages = emptyMap(),
        )
        return DemoMail(summary, body, folder, attachmentBytes)
    }

    /** Which demo folder a message belongs to; absent or unrecognised means INBOX. */
    private fun parseFolder(o: JsonObject): SpecialFolder =
        when (o.get("folder")?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.lowercase()) {
            "drafts", "draft" -> SpecialFolder.DRAFTS
            "sent" -> SpecialFolder.SENT
            "junk" -> SpecialFolder.JUNK
            "trash" -> SpecialFolder.TRASH
            else -> SpecialFolder.INBOX
        }

    private fun parseAddresses(o: JsonObject, key: String, lang: String): List<MailAddress> =
        o.get(key)?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { el ->
            val a = el.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            val address = a.get("address")?.asString ?: return@mapNotNull null
            MailAddress(localized(a, "name", lang).ifBlank { null }, address)
        }.orEmpty()

    /** A plain string or a `{"zh", "en"}` pair, falling back to the other language rather than blank. */
    private fun localized(o: JsonObject, key: String, lang: String): String {
        val el = o.get(key) ?: return ""
        if (el.isJsonPrimitive) return el.asString
        if (!el.isJsonObject) return ""
        val pair = el.asJsonObject
        return pair.get(lang)?.asString ?: pair.get(if (lang == "zh") "en" else "zh")?.asString.orEmpty()
    }
}

interface MailDemoGate {
    fun matches(studentId: String, password: String): Boolean
    fun mailbox(): DemoMailbox
}

@Singleton
class AssetsMailDemoGate @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val appPreferences: AppPreferences,
) : MailDemoGate {
    private val box: DemoMailbox by lazy {
        runCatching {
            DemoMailFixture.parse(DemoDates.read(context), lang())
        }.getOrNull() ?: DemoMailbox.EMPTY
    }

    override fun matches(studentId: String, password: String) = box.matches(studentId, password)

    override fun mailbox(): DemoMailbox = box

    private fun lang(): String {
        val locale = AppLanguageManager.resolveExplicitLocale(appPreferences.appLanguage)
            ?: ConfigurationCompat.getLocales(context.resources.configuration)[0]
        return if (locale?.language == "zh") "zh" else "en"
    }
}

/** The demo mailbox's folders: each special folder under its own name, and no others. */
internal val DEMO_FOLDERS = ResolvedFolders(SpecialFolder.entries.associateWith { it.decodedName }, emptyList())

/** Turns what the compose screen is about to save or send into a [DemoMail] under [uid] -- entirely
 *  in memory; never touches the network or the real cache. */
internal fun outgoingDemoMail(mail: OutgoingMail, draft: Boolean, uid: Long): DemoMail {
    val now = Instant.now()
    val attachments = mail.attachments.mapIndexed { i, a ->
        MailAttachment(partId = "${i + 2}", fileName = a.fileName, contentType = a.contentType, sizeBytes = a.sizeBytes, contentId = null)
    }
    val summary = MailSummary(
        uid = uid, from = mail.from, replyTo = emptyList(), to = mail.to, cc = mail.cc,
        subject = mail.subject, sentAt = now, receivedAt = now,
        flags = MailFlags.NONE.copy(seen = true, draft = draft),
        sizeBytes = mail.body.length.toLong(), hasAttachments = attachments.isNotEmpty(),
        messageId = "<demo-out-$uid@${MailServerConfig.DOMAIN}>", inReplyTo = mail.inReplyTo, references = mail.references,
    )
    val body = MailBody(html = null, plain = mail.body, attachments = attachments, inlineImages = emptyMap())
    return DemoMail(summary, body, if (draft) SpecialFolder.DRAFTS else SpecialFolder.SENT, bcc = if (draft) mail.bcc else emptyList())
}

/**
 * The demo mailbox's folders as this run has changed them, seeded from the fixture on first use and
 * emptied when the account signs out: what [MailRepository] reads and writes in the demo, where no
 * socket opens. Every read and write holds the one lock.
 */
internal class DemoMailFolders(private val demo: MailDemoGate) {
    private val folders = mutableMapOf<String, MutableList<DemoMail>>()

    /** Next UID handed to a demo message composed in this session (draft save, or a sent copy) --
     *  guarded by [folders]' monitor alongside every other demo mutation. Well above the
     *  fixture's own `1_000 + index` range so the two never collide. */
    private var uidSeq = FIRST_COMPOSED_UID

    /** Seeds every folder the fixture names (spec §7.6's reviewer mailbox) from [MailDemoGate],
     *  not just INBOX -- so Drafts and Sent show their demo content instead of starting empty. */
    private fun ensureSeeded() {
        if (folders.isNotEmpty()) return
        val messages = demo.mailbox().messages
        SpecialFolder.entries.forEach { special ->
            val name = DEMO_FOLDERS.nameOf(special) ?: return@forEach
            folders[name] = messages.filter { it.folder == special }.toMutableList()
        }
    }

    /** A snapshot of [folder]'s demo mail; changed only through [mutate] and the calls below. */
    fun list(folder: String): List<DemoMail> = synchronized(folders) {
        ensureSeeded()
        folders.getOrPut(folder) { mutableListOf() }.toList()
    }

    fun <T> mutate(folder: String, action: (MutableList<DemoMail>) -> T): T = synchronized(folders) {
        ensureSeeded()
        action(folders.getOrPut(folder) { mutableListOf() })
    }

    fun page(folder: String) = list(folder).let { list -> MailPage(1, list.size, list.map { it.summary }, null) }

    fun update(folder: String, uid: Long, transform: (MailSummary) -> MailSummary) = mutate(folder) { list ->
        val i = list.indexOfFirst { it.summary.uid == uid }
        if (i >= 0) list[i] = list[i].copy(summary = transform(list[i].summary))
    }

    fun draftRecipients(folder: String, uid: Long): DraftRecipients {
        val draft = list(folder).firstOrNull { it.summary.uid == uid } ?: throw MailError.Protocol("gone")
        return DraftRecipients.of(draft.summary.to, draft.summary.cc, draft.bcc, page(folder).uidValidity)
    }

    /** [outgoingDemoMail] under a fresh [uidSeq] UID. */
    fun outgoing(mail: OutgoingMail, draft: Boolean) = outgoingDemoMail(mail, draft, synchronized(folders) { uidSeq++ })

    /** The mail [uid] out of [folder] and on top of [target]. */
    fun move(folder: String, uid: Long, target: String) {
        synchronized(folders) {
            ensureSeeded()
            val list = folders.getOrPut(folder) { mutableListOf() }
            list.firstOrNull { it.summary.uid == uid }?.let {
                list.remove(it)
                folders.getOrPut(target) { mutableListOf() }.add(0, it)
            }
        }
    }

    /** Every folder's demo mail. */
    fun all(): List<MailSummary> = synchronized(folders) {
        ensureSeeded()
        folders.values.flatten().map { it.summary }
    }

    fun clear() = synchronized(folders) {
        folders.clear()
        uidSeq = FIRST_COMPOSED_UID
    }

    private companion object {
        const val FIRST_COMPOSED_UID = 9_000L
    }
}

/**
 * Whether what was read under [signIn] is the real account's mail: the sign-in still stands, and
 * neither the demo mailbox nor the app-wide demo is in place. A demo mail's UID can name a real
 * mail's notification too, which only the real account's own mail may take down.
 */
internal fun MailAccount.readsRealMail(signIn: SignIn): Boolean = signIn.isCurrent && !isDemo
