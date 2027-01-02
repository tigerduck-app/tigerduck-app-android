package org.ntust.app.tigerduck.ui.screen.mail

import android.net.Uri
import androidx.annotation.VisibleForTesting
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.di.IoDispatcher
import org.ntust.app.tigerduck.mail.ComposeMode
import org.ntust.app.tigerduck.mail.MailAccount
import org.ntust.app.tigerduck.mail.MailError
import org.ntust.app.tigerduck.mail.MailErrors
import org.ntust.app.tigerduck.mail.SchoolMailRepository
import org.ntust.app.tigerduck.mail.SentCopyNotice
import org.ntust.app.tigerduck.mail.SentCopyNotices
import org.ntust.app.tigerduck.mail.SentCopyOrigin
import org.ntust.app.tigerduck.mail.compose.ComposeRules
import org.ntust.app.tigerduck.mail.compose.MailtoLink
import org.ntust.app.tigerduck.mail.compose.OutgoingAttachment
import org.ntust.app.tigerduck.mail.compose.OutgoingMail
import org.ntust.app.tigerduck.mail.compose.RecipientSuggestions
import org.ntust.app.tigerduck.mail.everyFile
import org.ntust.app.tigerduck.mail.sanitize.HtmlSanitizer
import org.ntust.app.tigerduck.mail.smtp.SentCopy
import org.ntust.app.tigerduck.mail.store.HeldSendStore
import org.ntust.app.tigerduck.mail.store.MailCache
import org.ntust.app.tigerduck.shared.RequestStop
import org.ntust.app.tigerduck.shared.account.SignIn
import java.io.File
import java.time.Instant
import java.util.UUID
import javax.inject.Inject

/**
 * Plain-text compose (spec §6.4, §8.4). A failed send keeps every field; there is no outbox.
 *
 * Nothing here survives process death. Persisting draft state across it is deceptively easy to
 * get wrong -- a blank restore above a persistence cap, restored edits silently losing `dirty`,
 * and prefill re-running on an ordinary Activity recreation and wiping picked files are all
 * failure modes a partial attempt reintroduces. Losing typed text to a process death while the
 * picker is open is accordingly an accepted, ledgered trade-off.
 *
 * A mail confirmed for sending is the one exception (tigerduck-app#555): from the confirmation until
 * it has gone out or been taken back it is kept on the phone ([HeldSendStore]), and after the
 * system ends the app it opens here again for review ([reopen]), never sent on its own. A mail half
 * written as an update becomes required, which ends the app, is kept alike ([KeptForUpdate], #611).
 */
@OptIn(StartsAccountWork::class)
@HiltViewModel
class SchoolMailComposeViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val repository: SchoolMailRepository,
    private val account: MailAccount,
    private val cache: MailCache,
    private val pickedAttachmentReader: PickedAttachmentReader,
    private val sentCopyNotices: SentCopyNotices,
    @IoDispatcher internal val io: CoroutineDispatcher,
    private val heldSends: HeldSendStore,
) : ViewModel() {
    val mode: ComposeMode = runCatching { ComposeMode.valueOf(savedStateHandle.get<String>("mode").orEmpty()) }
        .getOrDefault(ComposeMode.NEW)
    private val sourceFolder: String = savedStateHandle.get<String>("folder").orEmpty()
    private val sourceUid: Long = savedStateHandle.get<Long>("uid") ?: -1L

    /**
     * Whether the system rebuilt this composer from saved state after ending the app. Such a one
     * keeps nothing, so it opens as if afresh; the app opens another for a mail kept for its send
     * (MainActivityHost's reopenHeldMail), and this one, untouched, gives way to it.
     */
    private val rebuilt: Boolean = savedStateHandle.contains(OPENED).also { savedStateHandle[OPENED] = true }

    /**
     * A kept mail to show again rather than a form to fill in ([reopen]), named by the route the
     * app opens for it; not for a composer rebuilt from saved state, which is not the one opened.
     */
    private val reopening: String? = savedStateHandle.get<String>(HELD)?.takeIf { it.isNotBlank() && !rebuilt }

    /**
     * The mail kept for this composer's send ([HeldSendStore]), from its first send on, or the one
     * it reopened, set on the IO dispatcher the moment it is adopted: a composer closed while it
     * read the mail still lets go of it ([onCleared]).
     */
    @Volatile private var heldId: String? = null
    private val forUpdate = KeptForUpdate(io)

    /** The sign-in this mail was opened under. Its student gone, or the mailbox another's or the demo's, nothing of it is written any more. */
    private val openedUnder: SignIn = account.currentSignIn
    private val stillTheirs: Boolean get() = !account.hasLeft(openedUnder) && account.inMailboxOf(openedUnder)
    internal val captures = ComposeCaptures(cache, savedStateHandle, io) { stillTheirs && _state.value.run { !sending && !savesOnceAttached } }

    private val fromList: Boolean = savedStateHandle.get<Boolean>("fromList") == true

    /**
     * The screen this compose closes back to, which is where a missing sent copy is told: the mail
     * being answered or forwarded, the mail a `mailto:` link was tapped in (it rides along as the
     * source), or the list for a new mail, a draft and a mail answered from the list's own menu.
     */
    private val sentCopyOrigin: SentCopyOrigin =
        if (sourceUid >= 0 && mode != ComposeMode.DRAFT && !fromList) SentCopyOrigin.Message(sourceFolder, sourceUid) else SentCopyOrigin.List

    /** A new mail started from a `mailto:` link tapped in a mail. */
    private val mailto: MailtoLink.Draft? =
        savedStateHandle.get<String>("mailto")?.takeIf { mode == ComposeMode.NEW }?.let(MailtoLink::parse)

    sealed interface ComposeError {
        data class InvalidRecipients(val tokens: List<String>) : ComposeError
        data object NoRecipient : ComposeError
        /** Also shown for a picked attachment whose size could not be determined at all (spec:
         *  never silently drop it -- an unmeasurable file is treated the same as an over-budget
         *  one, since it can't be proven to fit either). */
        data object TooLarge : ComposeError
        data class SendFailed(val error: MailError) : ComposeError
        data class DraftFailed(val error: MailError) : ComposeError
    }

    /** What leaving compares against; recipients as their [RecipientField.entries]. */
    data class Fields(
        val to: List<String> = emptyList(),
        val cc: List<String> = emptyList(),
        val bcc: List<String> = emptyList(),
        val subject: String = "",
        val body: String = "",
        val attachmentIds: List<String> = emptyList(),
    )

    enum class RecipientSlot { TO, CC, BCC }

    data class UiState(
        val loading: Boolean = false,
        val to: RecipientField = RecipientField(),
        val cc: RecipientField = RecipientField(),
        val bcc: RecipientField = RecipientField(),
        val showCcBcc: Boolean = false,
        val subject: String = "",
        val body: String = "",
        val attachments: List<ComposeAttachment> = emptyList(),
        /** Picked documents still being described/measured off the [io] dispatcher -- a count,
         *  not a flag, so two overlapping picks don't clear each other's pending state. */
        val pendingPicks: Int = 0,
        /** The recipient fields a contact picked is still being read for ([readingContact]). */
        val contactsReading: Set<RecipientSlot> = emptySet(),
        /** The last pick had a file that did not fit; see [edited]. */
        internal val pickRefused: Boolean = false,
        /** A draft to save once the picks have loaded ([saveDraft]). Nothing more can be attached meanwhile. */
        val savesOnceAttached: Boolean = false,
        val sending: Boolean = false,
        /** A failed [prefill]/[retryPrefill], kept entirely separate from [error]: an attachment
         *  change, an empty pick, or a send/save validation error or failure must never clear the
         *  Retry action this drives -- only a successful load does. */
        val loadError: MailError? = null,
        val error: ComposeError? = null,
        /** Whether the popup raised for [error] has been dismissed. Kept apart from [error] itself
         *  so dismissing the popup never clears the inline message -- they are two separate views
         *  of the same failure (spec: the popup is *in addition to* the inline text, not instead of
         *  it). Every place that sets [error] to a new value -- including one that is structurally
         *  equal to the last one, e.g. a repeated [ComposeError.TooLarge] -- resets this to false so
         *  the popup is never silently swallowed by an old acknowledgement. */
        val errorAcknowledged: Boolean = false,
        val done: Boolean = false,
        val savedDraft: Boolean = false,
        /**
         * A send the student confirmed, held for [SEND_HOLD_MS] before it goes out, so Undo can
         * still take it back (tigerduck-app#555). [sending] is true with it: the form is the one
         * being sent, and nothing else may be sent or saved, nor the screen left, meanwhile.
         */
        val holding: Boolean = false,
        /** An Undo took the held mail back; the screen says so once and [acknowledgeUndone]s it. */
        val undone: Boolean = false,
        /**
         * The files of a mail opened again after the app was ended ([reopen]) that could not be
         * kept: told in the form until the student sends it again, so they can pick them anew.
         */
        val lostAttachments: List<String> = emptyList(),
        /** The people the recipient fields suggest, from the mail on the phone; see [suggestions]. */
        val contacts: List<RecipientSuggestions.Contact> = emptyList(),
        internal val baseline: Fields = Fields(),
    ) {
        internal val fields get() = Fields(to.entries, cc.entries, bcc.entries, subject, body, attachments.map { it.id })
        /** Anything changed since the screen opened — leaving asks to save a draft (spec §6.4). */
        val dirty: Boolean get() = fields != baseline

        /** Whether leaving would lose anything: a change, or a pick still loading. */
        val hasChanges: Boolean get() = dirty || picking
    }

    /** Who a new message is to when the screen was opened for someone, such as a course member. */
    private val prefilledTo: String = savedStateHandle.get<String>("to").orEmpty()

    private val _state = MutableStateFlow(initialState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    /**
     * Moved by every sign-out, every student signing in over another and every move of the app-wide
     * demo ([MailAccount.screensClear]), on the main thread: a load of the contacts lands only while it
     * has not moved since the load began. The sign-in is not enough, as a student change is told before
     * the next sign-in ends it.
     */
    private var contactsTicket = 0

    init {
        // Kept on the phone for the account they came from alone (tigerduck-app#552), and not shown in the
        // demo. Subscribed before this constructor returns, as the repository subscribes, so no change can
        // come between the load starting and the screen hearing of it: the stream replays nothing.
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            account.screensClear.collect {
                contactsTicket++
                _state.update { it.copy(contacts = emptyList()) }
            }
        }
        loadContacts()
        viewModelScope.launch { forUpdate.follow(::writtenForUpdate) }
    }

    /**
     * Ranks the people in the mail on the phone for the recipient fields, once, off the main
     * thread: a few thousand mail to read. Nothing is suggested when that fails, and nothing of an
     * account that left meanwhile.
     */
    private fun loadContacts() {
        val ticket = contactsTicket
        viewModelScope.launch {
            val signIn = account.currentSignIn
            val contacts = try {
                withContext(io) {
                    RecipientSuggestions.contacts(repository.correspondence(), repository.selfAddress().address, Instant.now())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return@launch
            }
            if (ticket == contactsTicket && signIn.isCurrent) _state.update { it.copy(contacts = contacts) }
        }
    }

    /**
     * A new message opened for someone starts addressed to them, and that address is its
     * baseline: backing out untouched asks nothing about a draft.
     */
    private fun initialState(): UiState {
        if (mode != ComposeMode.NEW || prefilledTo.isBlank()) return UiState()
        val to = RecipientField.of(prefilledTo)
        return UiState(to = to, baseline = Fields(to = to.entries))
    }

    private var prefillStarted = false
    private var inReplyTo: String? = null
    private var references: String? = null

    /** True only once [prefill]/[retryPrefill] actually loaded the original mail. A form whose
     *  source never loaded must never be treated as replacing a draft, discarding one, or
     *  answering an original it never confirmed. */
    private var sourceLoaded = false

    /** What a reopened draft's UID was read under; under another, or an unknown one, it may name another draft. */
    private var draftValidity: Long? = null

    /** Whether the form is a stored draft's, read in full: what saving replaces and [deleteDraft] deletes. */
    val opensStoredDraft: Boolean get() = sourceLoaded && mode == ComposeMode.DRAFT && draftValidity != null

    /** Which text fields the user has typed into this session (in-memory only). A successful load
     *  keeps an edited field's current value instead of overwriting it with the freshly computed
     *  one -- both on the very first [prefill] (unlikely to matter, since fields start blank) and
     *  on [retryPrefill] after a failure, which is the case this actually protects. */
    private class Edited {
        var to = false
        var cc = false
        var bcc = false
        var subject = false
        var body = false
    }
    private val edited = Edited()

    /** Starts the one load this form ever needs. A second call -- the screen's `LaunchedEffect`
     *  re-entering after an ordinary Activity recreation (a dark-mode switch, say), not a process
     *  death -- does nothing, whether the first load is still running, already succeeded, or
     *  already failed. Only [retryPrefill] can start another. */
    fun prefill(labels: ComposePrefill.Labels) {
        if (prefillStarted) return
        prefillStarted = true
        runPrefill(labels)
    }

    /** Retries after a failed [prefill]. Refuses to overlap a load already running ("never two at
     *  once") but is otherwise unguarded -- the screen only ever wires this to the Retry action it
     *  shows while [UiState.loadError] is set. */
    fun retryPrefill(labels: ComposePrefill.Labels) {
        if (_state.value.loading || _state.value.savesOnceAttached) return
        runPrefill(labels)
    }

    private fun runPrefill(labels: ComposePrefill.Labels) {
        reopening?.let { id ->
            reopen(id)
            return
        }
        mailto?.let { link ->
            // Filled in once, from the link alone: nothing to load, and the fields as the link
            // left them are the baseline, so backing out untouched asks nothing.
            _state.update {
                val to = RecipientField.of(link.to)
                val cc = RecipientField.of(link.cc)
                it.copy(
                    to = to, cc = cc, subject = link.subject, body = link.body,
                    showCcBcc = cc.entries.isNotEmpty(),
                    baseline = Fields(to.entries, cc.entries, emptyList(), link.subject, link.body, emptyList()),
                )
            }
            return
        }
        if (mode == ComposeMode.NEW || sourceUid < 0) return
        viewModelScope.launch {
            // Every part read under one sign-in, the one a rejection is for too (spec §7.4): a read let go once it
            // has ended is a load discarded, no error of the mail's, and one of a student who left is not the next one's.
            val signIn = account.currentSignIn
            _state.update { it.copy(loading = true, loadError = null) }
            try {
                val original = repository.summary(sourceFolder, sourceUid, signIn) ?: throw MailError.Protocol("message is gone")
                val body = repository.body(sourceFolder, sourceUid, signIn)
                // Two full jsoup passes (sanitize, then plainText) over whatever the original
                // sender sent. viewModelScope resumes on Main.immediate, so left here it quoted a
                // large HTML mail by janking the compose screen; it belongs on [io] like every other
                // non-trivial piece of work here. The sign-in is asked again after: an account that moved meanwhile gets nothing.
                val text = body.plain ?: withContext(io) {
                    body.html?.let { HtmlSanitizer.plainText(HtmlSanitizer.sanitize(it, allowRemoteImages = false).html) }.orEmpty()
                }
                if (!signIn.isCurrent) throw MailError.Abandoned()
                val self = repository.selfAddress().address
                val draft = when (mode) {
                    ComposeMode.REPLY -> ComposePrefill.reply(original, text, all = false, selfAddress = self, labels = labels)
                    ComposeMode.REPLY_ALL -> ComposePrefill.reply(original, text, all = true, selfAddress = self, labels = labels)
                    ComposeMode.FORWARD -> ComposePrefill.forward(original, text, labels)
                    ComposeMode.DRAFT, ComposeMode.NEW ->
                        ComposePrefill.draft(original, text, repository.draftRecipients(sourceFolder, sourceUid, signIn))
                }
                val readUnder = body.uidValidity ?: throw MailError.Protocol("no UIDVALIDITY")
                // Made anew between the two reads: the one's text with the other's recipients.
                if (mode == ComposeMode.DRAFT && draft.recipients.uidValidity != readUnder) throw MailError.FolderChanged()
                val carried = if (mode == ComposeMode.FORWARD || mode == ComposeMode.DRAFT) body.everyFile().map { it.carried(sourceFolder, sourceUid, readUnder) } else emptyList()
                val filled = draft.recipients.run { listOf(to, cc, bcc).map(RecipientField::of) }
                inReplyTo = draft.inReplyTo
                references = draft.references
                draftValidity = draft.recipients.uidValidity
                sourceLoaded = true
                _state.update {
                    // A recipient field nobody has typed into has no text being typed either, so
                    // replacing it whole cannot take anything out from under the field on screen
                    // (see RecipientField.draft).
                    val to = if (edited.to) it.to else filled[0]
                    val cc = if (edited.cc) it.cc else filled[1]
                    val bcc = if (edited.bcc) it.bcc else filled[2]
                    val subject = if (edited.subject) it.subject else draft.subject
                    val body2 = if (edited.body) it.body else draft.body
                    val next = it.copy(
                        loading = false, to = to, cc = cc, bcc = bcc, subject = subject, body = body2,
                        showCcBcc = it.showCcBcc || cc.entries.isNotEmpty() || bcc.entries.isNotEmpty(),
                        // Local picks made while the load had failed are kept; the carried
                        // originals are simply added alongside them, never replacing the list.
                        attachments = it.attachments + carried,
                    )
                    // The baseline is always this fresh prefill's own fields, never the user's
                    // edits -- an edit made before or after a retry must still leave the form dirty.
                    next.copy(
                        baseline = Fields(
                            filled[0].entries, filled[1].entries, filled[2].entries,
                            draft.subject, draft.body, carried.map { c -> c.id },
                        ),
                    )
                }
            } catch (e: MailError) {
                if (e is MailError.AuthFailed) account.onAuthFailure(signIn)
                _state.update { it.copy(loading = false, loadError = e.takeUnless { it is MailError.Abandoned }) }
            }
        }
    }

    /**
     * Shows kept mail [id] again, as it was when its send was confirmed: the system ended the app
     * while the send was held or under way. One whose send had started may have gone out, and
     * says so as a send that could not be confirmed does; nothing is sent until the student sends
     * it again. A mail that cannot be read, or is not the signed-in student's, leaves an empty
     * form. Leaving it asks about a draft, as for anything unsent.
     */
    private fun reopen(id: String) {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, loadError = null) }
            val signIn = account.currentSignIn
            val held = try {
                withContext(io) { account.heldMailOwner?.let { heldSends.adopt(id, it) }?.also { heldId = id } }
            } catch (e: CancellationException) {
                // Closed while it read: an adoption that went through still lets go, or no composer
                // could open the mail again before the next restart.
                heldId?.let { adopted -> withContext(io + NonCancellable) { heldSends.release(adopted) } }
                throw e
            }
            // Read for a student who has left since: not this one's to see.
            if (held != null && !signIn.isCurrent) {
                heldId = null
                withContext(io) { heldSends.release(id) }
            }
            if (held == null || !signIn.isCurrent) {
                _state.update { it.copy(loading = false) }
                return@launch
            }
            val fields = held.fields
            inReplyTo = fields.inReplyTo
            references = fields.references
            sourceLoaded = fields.sourceLoaded
            draftValidity = fields.sourceUidValidity
            val cc = RecipientField().typed(fields.cc, "")
            val bcc = RecipientField().typed(fields.bcc, "")
            _state.update {
                it.copy(
                    loading = false,
                    to = RecipientField().typed(fields.to, ""), cc = cc, bcc = bcc,
                    showCcBcc = cc.entries.isNotEmpty() || bcc.entries.isNotEmpty(),
                    subject = fields.subject, body = fields.body,
                    attachments = held.attachments.mapNotNull(ComposeAttachment::ofKept),
                    lostAttachments = held.missing,
                    error = if (held.sendingSinceMs != null) ComposeError.SendFailed(MailError.SendUnconfirmed()) else null,
                    errorAcknowledged = false,
                )
            }
        }
    }

    /**
     * Applies [change] to one recipient field and returns what the field became. The field on
     * screen hands every edit over as a change rather than a finished value, so it always applies
     * to the latest state, never to the copy the screen last drew, which trails the typing by a
     * frame. Only a change to the recipients themselves counts as an edit: finishing a bubble or
     * opening one to look at it moves nothing that would be sent.
     */
    fun updateRecipients(slot: RecipientSlot, change: (RecipientField) -> RecipientField): RecipientField {
        var updated = RecipientField()
        var changed = false
        _state.update { s ->
            val before = s.recipients(slot)
            updated = change(before)
            changed = updated.entries != before.entries
            val next = s.withRecipients(slot, updated)
            if (changed) next.edited() else next
        }
        if (changed) {
            when (slot) {
                RecipientSlot.TO -> edited.to = true
                RecipientSlot.CC -> edited.cc = true
                RecipientSlot.BCC -> edited.bcc = true
            }
        }
        return updated
    }

    fun setSubject(value: String) { edited.subject = true; _state.update { it.copy(subject = value) } }
    fun setBody(value: String) { edited.body = true; _state.update { it.copy(body = value) } }

    /** A field takes the focus, [slot] when it is a recipient one ([withFocusOn]). */
    fun fieldFocused(slot: RecipientSlot?) = _state.update { it.withFocusOn(slot) }

    /** Dismisses the error popup without touching [UiState.error] -- the inline message stays. */
    fun acknowledgeError() = _state.update { it.copy(errorAcknowledged = true) }

    fun addAttachments(list: List<ComposeAttachment?>) = _state.update { it.withPicked(list) }

    fun removeAttachment(id: String) = _state.update { s -> s.copy(attachments = s.attachments.filterNot { it.id == id }).edited() }.also { captures.discard(listOf(Uri.parse(id))) }

    /**
     * Resolves each picked document's metadata off the injected [io] dispatcher (never Main) via
     * [pickedAttachmentReader], then merges the results in ([withPicked]). [UiState.pendingPicks]
     * tracks the in-flight count so [send] can refuse to run, and [saveDraft] wait, while the form
     * isn't done changing yet. A `null` result (no size to be had, or its provider threw) shows the same [ComposeError.TooLarge] an over-budget one does.
     */
    fun addPicked(uris: List<Uri?>) {
        if (uris.isEmpty() || _state.value.sending || _state.value.savesOnceAttached) return
        _state.update { it.pickStarted() }
        viewModelScope.launch {
            addAttachments(withContext(io) { uris.map { runCatching { pickedAttachmentReader.describe(it) }.getOrNull() } })
            captures.discard(uris - _state.value.attachments.map { Uri.parse(it.id) }.toSet())
            endPick { it.pickEnded() }
        }
    }

    /** The field of [slot] begins or ends reading the contacts picked for it. */
    fun readingContact(slot: RecipientSlot, reading: Boolean) = endPick { it.contactReading(slot, reading) }

    /** Applies [change], and goes on with a save that waited for the last pick. */
    private fun endPick(change: (UiState) -> UiState) {
        val waited = _state.value.savesOnceAttached
        _state.update(change)
        if (waited && _state.value.run { !savesOnceAttached && !pickRefused && !done && !picking }) saveDraft()
    }

    /** The validation [send] always runs before it actually ships the mail, shared with
     *  [requestSend] so the confirmation prompt sees exactly the same verdict a bare [send] would. */
    private fun sendValidationError(s: UiState): ComposeError? {
        val (to, cc, bcc) = s.parsedRecipients()
        val invalid = to.invalid + cc.invalid + bcc.invalid
        return when {
            !stillTheirs -> ComposeError.SendFailed(MailError.Abandoned())
            invalid.isNotEmpty() -> ComposeError.InvalidRecipients(invalid)
            to.addresses.isEmpty() && cc.addresses.isEmpty() && bcc.addresses.isEmpty() -> ComposeError.NoRecipient
            !s.fitsSizeLimit -> ComposeError.TooLarge
            else -> null
        }
    }

    /** Called when Send is tapped, before the "are you sure?" prompt. Runs the same validation
     *  [send] itself runs -- an invalid form sets the existing inline+popup error (never the
     *  confirmation) and returns false; a form that would actually go out sets nothing and returns
     *  true, letting the screen raise the confirmation. */
    fun requestSend(): Boolean {
        val s = _state.value
        if (s.sending || s.loading || s.picking) return false
        val error = sendValidationError(s)
        if (error != null) {
            _state.update { it.copy(error = error, errorAcknowledged = false) }
            return false
        }
        return true
    }

    /** How long a confirmed send waits for an Undo; zero in tests that are not about it. */
    @VisibleForTesting
    internal var sendHoldMs = SEND_HOLD_MS

    /** Answers the held send: true sends it now, false takes it back. Null while none is held. */
    private var heldSend: CompletableDeferred<Boolean>? = null

    /**
     * Sends the form as it is now, once [holdMs] has passed with no [undoSend]; [sendHeldNow]
     * ends the wait early. What goes out is what was confirmed: the form is read here, and cannot
     * change during the hold, the screen disabling it as for a send. The screen asks for longer
     * than [SEND_HOLD_MS] where the accessibility settings give an action more time
     * ([sendHoldMillis]).
     */
    fun send(holdMs: Long = sendHoldMs) {
        val s = _state.value
        if (s.sending || s.loading || s.picking) return
        val error = sendValidationError(s)
        if (error != null) return _state.update { it.copy(error = error, errorAcknowledged = false) }
        // The sign-in the student confirmed the send under: a mail held while another student
        // signed in over them must not go out as the next one's.
        val confirmedUnder = account.currentSignIn
        val answer = CompletableDeferred<Boolean>()
        heldSend = answer
        val id = heldId ?: UUID.randomUUID().toString()
        heldId = id
        forUpdate.sendBegins()
        _state.update { it.copy(sending = true, holding = true, undone = false, lostAttachments = emptyList()) }
        viewModelScope.launch {
            // Kept first, so the hold never runs with the mail on screen alone; still sent if it cannot be.
            forUpdate.writing { keep(id, s, confirmedUnder) }
            val goes = withTimeoutOrNull(holdMs) { answer.await() } ?: true
            heldSend = null
            if (!goes || !confirmedUnder.isCurrent || RequestStop.isStopped) {
                if (!goes || account.hasLeft(confirmedUnder)) forUpdate.writing { heldSends.forget(id) } // else kept: the student is here
                _state.update { it.copy(sending = false, holding = false, undone = !goes) }
                return@launch
            }
            // From here the mail may reach the server: after a restart it says it may have gone out.
            val mark = forUpdate.writing { heldSends.markSending(id) }
            // Asked again after that write: the mail is the confirming student's alone, kept while they are here.
            if (!confirmedUnder.isCurrent || RequestStop.isStopped) {
                forUpdate.writing { if (account.hasLeft(confirmedUnder)) heldSends.forget(id) else mark?.let { heldSends.unmarkSending(id, it) } }
                _state.update { it.copy(sending = false, holding = false) }
                return@launch
            }
            // Unmarked, it is not kept at all, rather than offered again as unsent.
            if (mark == null) forUpdate.writing { heldSends.forget(id) }
            _state.update { it.copy(holding = false) }
            ship(s, confirmedUnder, mark)
        }
    }

    /**
     * Keeps the confirmed form [s] on the phone as mail [id] of the signed-in student, unless
     * [signIn] has ended. Reads the encrypted store and copies each file: for the IO dispatcher.
     */
    private fun keep(id: String, s: UiState, signIn: SignIn): Boolean {
        val owner = account.heldMailOwner ?: return false
        val fields = HeldSendStore.Fields(
            mode.name, sourceFolder, sourceUid, sourceLoaded, inReplyTo, references,
            s.to.entries, s.cc.entries, s.bcc.entries, s.subject, s.body, draftValidity, fromList,
        )
        return heldSends.keep(id, owner, fields, s.attachments.map { it.toKeep() }, signIn)
    }

    /**
     * What to keep once requests are stopped and a send or a load under way has ended; null for a
     * form left as it opened. One that may have gone out says so again, and stays kept.
     */
    private suspend fun writtenForUpdate(): KeptForUpdate.Mail? {
        val s = _state.first { !it.sending && !it.loading && !it.picking }
        if (!s.dirty || s.done || !RequestStop.isStopped) return null
        val id = heldId ?: UUID.randomUUID().toString().also { heldId = it }
        val signIn = account.currentSignIn
        val mayHaveGone = (s.error as? ComposeError.SendFailed)?.error is MailError.SendUnconfirmed
        return KeptForUpdate.Mail(
            keep = { if (!_state.value.done && keep(id, s, signIn) && mayHaveGone) heldSends.markSending(id) },
            letGo = { if (!mayHaveGone) heldSends.forget(id) },
        )
    }

    /**
     * The kept mail goes with its copies once nothing is left to resolve: it went out, or was saved
     * as a draft or discarded. NonCancellable: the screen closes right after.
     */
    private suspend fun dropHeld() {
        val id = heldId ?: return
        heldId = null
        withContext(NonCancellable) { forUpdate.writing { heldSends.delete(id) } }
    }

    /**
     * Takes the held send back, the form left as it was for the student to change and send
     * again. Nothing once it has gone out.
     */
    fun undoSend(): Boolean = heldSend?.complete(false) == true

    /**
     * Ends the hold and sends at once: the screen is leaving the foreground, to another app, the
     * recent apps or the screen turning off, where Undo is out of reach. Held on, the mail would be
     * lost with the screen if the app were then closed; sent now, it goes as a send without a hold
     * would have.
     */
    fun sendHeldNow() {
        heldSend?.complete(true)
    }

    fun acknowledgeUndone() = _state.update { it.copy(undone = false) }

    /** Sends the form [s] as it was confirmed under [confirmedUnder], kept as [mark] marked it. */
    private fun ship(s: UiState, confirmedUnder: SignIn, mark: HeldSendStore.SendingMark?) {
        val (to, cc, bcc) = s.parsedRecipients()
        val signIn = account.currentSignIn // before the mail goes out: a notice stays the sign-in's it went under
        withStaged(onError = { error ->
            // Failed for sure, the mail is back in the editor alone, as after an Undo. One that may
            // have gone out stays kept as sending, to say so after a restart. Before the form can
            // be sent again: a retry keeps the mail under the same id. Stopped requests keep it, unsent.
            if (error !is MailError.SendUnconfirmed) heldId?.let { id ->
                forUpdate.writing { if (mark != null && RequestStop.isStopped) heldSends.unmarkSending(id, mark) else heldSends.forget(id) }
            }
            ComposeError.SendFailed(error)
        }) { attachments ->
            // Staging can take a while: a student signed in over the one who confirmed it sends none of it.
            if (!confirmedUnder.isCurrent) throw MailError.Abandoned()
            val mail = OutgoingMail(repository.selfAddress(), to.addresses, cc.addresses, bcc.addresses,
                s.subject.trim(), s.body, attachments, inReplyTo, references)
            val answered = if (sourceLoaded && (mode == ComposeMode.REPLY || mode == ComposeMode.REPLY_ALL)) sourceFolder to sourceUid else null
            val copy = repository.send(mail, answered)
            // The sent copy's APPEND logs in with the same stored password the send just used, so
            // a rejection there is the §7.4 rejected password and has to reach the account -- even
            // though the send itself succeeded and nothing was thrown for [withStaged] to classify.
            if (copy is SentCopy.Failed && copy.error is MailError.AuthFailed) account.onAuthFailure(signIn)
            if (opensStoredDraft) discardSentDraft(confirmedUnder)
            // The mail went out, but its copy did not reach the sent folder. A notice, never an
            // [UiState.error]: the send succeeded, so failing the screen over it would tell the
            // user the opposite of what happened. It is reported before the screen closes, to
            // stay on the screens it goes back to until the user dismisses it.
            SentCopyNotice.of(copy)?.let { sentCopyNotices.report(it, sentCopyOrigin, signIn) }
            dropHeld()
            _state.update { it.copy(done = true) }
        }
    }

    /**
     * Best-effort: the mail already sent successfully, so a failure here (e.g. a
     * [MailError.FolderChanged] against the drafts folder) must never surface as a send failure --
     * it only leaves the old draft copy behind, which is harmless. Cancellation is not "best
     * effort" and always propagates.
     */
    private suspend fun discardSentDraft(sentUnder: SignIn) {
        try {
            repository.discardDraft(sourceUid, draftValidity) { sentUnder.isCurrent }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Left in place; see kdoc above.
        }
    }

    /** Saves the mail as a draft, once every pick still loading is in it. */
    fun saveDraft() {
        val s = _state.value
        if (s.sending || s.loading) return
        if (s.picking) return _state.update { it.copy(savesOnceAttached = true) }
        val (to, cc, bcc) = s.parsedRecipients()
        val invalid = to.invalid + cc.invalid + bcc.invalid
        // A draft may legitimately have no recipients yet -- only a token that couldn't be read
        // at all, or an over-budget attachment, blocks saving.
        val error = when {
            !stillTheirs -> ComposeError.DraftFailed(MailError.Abandoned())
            invalid.isNotEmpty() -> ComposeError.InvalidRecipients(invalid)
            !s.fitsSizeLimit -> ComposeError.TooLarge
            else -> null
        }
        if (error != null) return _state.update { it.copy(error = error, errorAcknowledged = false) }
        val askedUnder = account.currentSignIn
        withStaged(onError = { ComposeError.DraftFailed(it) }) { attachments ->
            val mail = OutgoingMail(repository.selfAddress(), to.addresses, cc.addresses, bcc.addresses,
                s.subject.trim(), s.body, attachments, inReplyTo, references)
            repository.saveDraft(mail, replacingUid = if (opensStoredDraft) sourceUid else null, draftValidity) { askedUnder.isCurrent }
            dropHeld()
            _state.update { it.copy(done = true, savedDraft = true) }
        }
    }

    /** The student goes on writing: a save still waiting for files is no longer wanted. */
    fun stopWaitingToSave() = _state.update { it.copy(savesOnceAttached = false) }

    fun discard() {
        viewModelScope.launch { dropHeld() }
        _state.update { it.copy(done = true, savesOnceAttached = false) }
    }

    /**
     * Throws the mail away. One opened from the drafts takes its stored draft to the Trash with it,
     * and stays open when that fails; [discard] leaves the stored draft as it was. Never deletes
     * for good: without a Trash to move to, the draft stays.
     */
    fun deleteDraft() {
        if (_state.value.sending) return
        if (!opensStoredDraft) return discard()
        whileSending(onError = { ComposeError.DraftFailed(it) }) {
            val signIn = account.currentSignIn
            if (!stillTheirs) throw MailError.Abandoned()
            if (repository.deletesPermanently(sourceFolder) { signIn.isCurrent }) throw MailError.Protocol("no trash to move the draft to")
            repository.delete(sourceFolder, sourceUid, draftValidity) { signIn.isCurrent }
            dropHeld()
            _state.update { it.copy(done = true) }
        }
    }

    /**
     * Lets go of the kept mail: one still to resolve stays for after a restart, as when the system
     * closes the app mid-send; one taken back or failed goes with its copies ([HeldSendStore.release]).
     */
    override fun onCleared() {
        val id = heldId
        // The view model's own scope is gone by now; a file or two to delete.
        CoroutineScope(io).launch { captures.delete(); id?.let(heldSends::release) }
    }

    /** Downloads carried-over attachments to temp files for the duration of [block], then deletes them. */
    private fun withStaged(onError: suspend (MailError) -> ComposeError, block: suspend (List<OutgoingAttachment>) -> Unit) = whileSending(onError) {
        val staging = File(cache.attachmentsDir, "${MailCache.OUTGOING_PREFIX}${UUID.randomUUID()}")
        try {
            block(_state.value.attachments.map { it.staged(staging) })
        } finally {
            // Back is refused while sending (the screen's BackHandler), but this still runs
            // under NonCancellable like SchoolMailMessageViewModel's own cleanup: a cancelled
            // job (process death, config change tearing down the nav entry) must not skip
            // deleting the staged files and leak them into cache/attachments forever.
            withContext(io + NonCancellable) { staging.deleteRecursively() }
        }
    }

    /** Runs [block] with the form held as for a send; what it throws is shown as [onError] makes it. */
    private fun whileSending(onError: suspend (MailError) -> ComposeError, block: suspend () -> Unit) {
        viewModelScope.launch {
            // As in [runPrefill]: the sign-in a rejection is for.
            val signIn = account.currentSignIn
            _state.update { it.copy(sending = true, pickRefused = false, error = null, errorAcknowledged = false) }
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val error = MailErrors.classify(e)
                if (error is MailError.AuthFailed) account.onAuthFailure(signIn)
                _state.update { it.copy(error = onError(error), errorAcknowledged = false) }
            } finally {
                _state.update { it.copy(sending = false) }
            }
        }
    }

    /**
     * This file ready to go out: a carried-over one downloaded into [staging]. Everything -- open, the
     * write, the close .use performs, and length() -- runs inside one withContext(io) so none of it
     * (least of all the FileOutputStream close, which can block on a flush) lands on Main.
     */
    private suspend fun ComposeAttachment.staged(staging: File): OutgoingAttachment = when (source) {
        is ComposeAttachment.Source.Local -> OutgoingAttachment(fileName, contentType, sizeBytes, source.open)
        is ComposeAttachment.Source.Original -> withContext(io) {
            val file = File(staging, UUID.randomUUID().toString())
            staging.mkdirs()
            file.outputStream().use { out -> repository.writeAttachment(source.folder, source.uid, source.partId, out, source.uidValidity) }
            OutgoingAttachment(fileName, contentType, file.length()) { file.inputStream() }
        }
    }

    companion object {
        /** How long a confirmed send waits for an Undo before it goes out (tigerduck-app#555). */
        const val SEND_HOLD_MS = 5_000L

        /** The route argument naming a kept mail to show again; see [reopening]. */
        private const val HELD = "held"

        /** Set in a composer's saved state once it has opened; see [rebuilt]. */
        private const val OPENED = "composerOpened"
    }
}

