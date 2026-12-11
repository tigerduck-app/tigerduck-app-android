package org.ntust.app.tigerduck.penpal

import android.content.Context
import android.content.SharedPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.auth.session.AccountScoped
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableChange
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.demo.DemoPenPals
import org.ntust.app.tigerduck.push.DocumentStamp
import org.ntust.app.tigerduck.push.StampedDocumentStore
import org.ntust.app.tigerduck.shared.account.SignIn
import java.io.IOException
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The account's `pen_pals` document as this device holds it (iOS PenPalPreferences.swift): the
 * nicknames, sections and order the class table list shows its pen pals with, and the student's
 * own nickname. An edit of the list is stamped here ([recordList]) and marked unsent, except the
 * demo's; its caller asks the sync ([PenPalsSyncer]). The server's copy is applied to the list
 * ([adopt]). The school's sign-out drops it ([org.ntust.app.tigerduck.auth.session.SchoolStores]).
 */
@Singleton
class PenPalPreferences internal constructor(
    private val prefs: SharedPreferences,
    /** The class table list, whose pen pals the document names, places and orders. */
    private val list: ImportedClassTableStore,
    /** Whether a sign-in is the demo account's, whose edits are never marked unsent ([DemoPenPals.covers]). */
    private val covers: (SignIn) -> Boolean,
    private val now: () -> Instant = Instant::now,
) : AccountScoped, StampedDocumentStore<PenPalsDocument> {
    @Inject constructor(@ApplicationContext context: Context, list: ImportedClassTableStore, demo: DemoPenPals) :
        this(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE), list, demo::covers)

    private val lock = Any()

    /** Held by [adopt] and by each list edit with its recording ([editingList]). */
    private val listEdits = Mutex()

    /** The server's copy an [adopt] is taking, which an edit made meanwhile is stamped after; guarded by [lock]. */
    private var incoming: PenPalsDocument? = null
    private val _stored = MutableStateFlow(PenPalsWire.read(prefs.getString(KEY_DOCUMENT, null)))
    val stored: StateFlow<PenPalsDocument> = _stored.asStateFlow()

    private val _ownNickname = MutableStateFlow(_stored.value.ownNickname?.value.orEmpty())

    /** The student's own nickname; empty for none. */
    val ownNickname: StateFlow<String> = _ownNickname.asStateFlow()

    /** What the student's own class table is called: the own nickname, else [studentId]. */
    fun ownName(studentId: String): String = ownNickname.value.ifEmpty { studentId }

    override val hasUnsentChanges: Boolean get() = prefs.getBoolean(KEY_UNSENT, false)

    /**
     * What a run sends. With nothing unsent it sends no pen pal's entry, so an entry the backend
     * dropped, as it does for a pairing that ended, is not sent again after every read; else the
     * entries of the pen pals in the list alone. Read once the list is loaded ([withListLoaded]).
     */
    override fun toSend(): PenPalsDocument = synchronized(lock) { _stored.value.keepingEntries(sentIds(list.tables.value.people)) }

    /** Returns whether the document changed. */
    fun setOwnNickname(nickname: String, signIn: SignIn): Boolean = change(signIn) { document, at -> document.withOwnNickname(nickname, at) }

    /** Records [people], the list as an edit of it left it; returns whether the document changed. */
    fun recordList(people: List<ImportedPerson>, signIn: SignIn): Boolean = change(signIn) { document, at -> document.recorded(people, at) }

    /**
     * An imported class table that became the pen pal [people] holds under one of [ids] keeps its
     * nickname, section and place, stamped at the time they paired: what another device chose for
     * the pen pal since then is newer and wins the merge. A value the document already holds is
     * kept. Returns whether the document changed.
     */
    fun keepImports(ids: Collection<String>, people: List<ImportedPerson>, signIn: SignIn): Boolean {
        val keys = ids.mapTo(HashSet(), PenPalsDocument::key)
        return change(signIn) { document, _ ->
            people.fold(document) { next, person ->
                val pairedAt = person.penPal?.pairedAt
                if (pairedAt == null || PenPalsDocument.key(person.id) !in keys) next else next.carrying(person, people, DocumentStamp.of(pairedAt))
            }
        }
    }

    /**
     * Takes the server's copy and applies it to the list, between list edits ([editingList]). A
     * copy the list could not be saved with is not kept either: the next rename or move would
     * stamp the list's older values as new edits over it. That throws, so the run is owed and tried
     * again. Once the server holds every change made here, nothing is left to send. Nothing
     * follows it, so it returns false.
     */
    override suspend fun adopt(synced: PenPalsDocument, signIn: SignIn): Boolean = listEdits.withLock {
        if (!signIn.isCurrent) return@withLock false
        val people = list.load().people
        // The entries this device's side of the merge holds, decided once, so the list and the document take one merge.
        val sent = synchronized(lock) {
            incoming = synced
            sentIds(people)
        }
        try {
            // Once the list is written the document is too: a cancellation must not part the two.
            withContext(NonCancellable) {
                if (shown(synced, sent, people) != people) {
                    when (list.update(signIn) { shown(synced, sent, it) }) {
                        ImportedClassTableChange.SAVED -> Unit
                        ImportedClassTableChange.FAILED -> throw IOException("pen_pals: the class table list could not be saved")
                        ImportedClassTableChange.SKIPPED -> return@withContext
                    }
                }
                keep(synced, sent, signIn)
            }
        } finally {
            synchronized(lock) { incoming = null }
        }
        false
    }

    /**
     * Runs [edit]: a write of the list and the recording of it here ([recordList], [keepImports]),
     * with no [adopt] between the two, as the iPhone's main actor runs them in one step. An adopt
     * between them would show the server's value on the list while the document keeps the edit's.
     * Once begun it runs to its end, cancelled or not, so a write is never left unrecorded: keep it
     * to the list's own writes, and never call [adopt] inside it.
     */
    suspend fun <T> editingList(edit: suspend () -> T): T = listEdits.withLock { withContext(NonCancellable) { edit() } }

    /** These preferences once the list they apply to has been read from its file, as a run needs them. */
    internal suspend fun withListLoaded(): PenPalPreferences {
        list.load()
        return this
    }

    /** At the school's sign-out: the document and its unsent mark. */
    override fun forgetAccount() = clear()

    fun clear() = synchronized(lock) {
        prefs.edit().remove(KEY_DOCUMENT).remove(KEY_UNSENT).apply()
        publish(PenPalsDocument())
    }

    /** The pen pals whose entries this device sends: none while nothing is unsent, else those of [people]. */
    private fun sentIds(people: List<ImportedPerson>): Set<String> =
        if (!hasUnsentChanges) emptySet() else people.filter { it.penPal != null }.mapTo(HashSet()) { it.id }

    /** The stored copy with the entries of [sent], merged with [synced]. */
    private fun merged(synced: PenPalsDocument, sent: Set<String>): PenPalsDocument =
        PenPalsDocument.merged(local = _stored.value.keepingEntries(sent), server = synced)

    /** [people] as the merge of [synced] shows them. */
    private fun shown(synced: PenPalsDocument, sent: Set<String>, people: List<ImportedPerson>): List<ImportedPerson> =
        synchronized(lock) { merged(synced, sent) }.appliedTo(people)

    /**
     * Keeps the merge of [synced] as the document, merged again so an own nickname set since the
     * list was written, stamped later, stays; once it is [synced] itself, nothing is left to send.
     */
    private fun keep(synced: PenPalsDocument, sent: Set<String>, signIn: SignIn) {
        signIn.ifCurrent {
            synchronized(lock) {
                val merged = merged(synced, sent)
                val editor = prefs.edit()
                if (merged != _stored.value) editor.putString(KEY_DOCUMENT, PenPalsWire.json(merged).toString())
                if (merged == synced) editor.putBoolean(KEY_UNSENT, false)
                editor.apply()
                publish(merged)
            }
        }
    }

    private fun change(signIn: SignIn, edit: (PenPalsDocument, DocumentStamp) -> PenPalsDocument): Boolean = signIn.ifCurrent {
        synchronized(lock) {
            val before = _stored.value
            // During an adopt, after the server's values too, as an edit made once it is done would be.
            val stamp = (incoming?.let { PenPalsDocument.merged(local = before, server = it) } ?: before).stamp(now())
            val next = edit(before, stamp)
            if (next == before) return@synchronized false
            val editor = prefs.edit().putString(KEY_DOCUMENT, PenPalsWire.json(next).toString())
            if (!covers(signIn)) editor.putBoolean(KEY_UNSENT, true)
            editor.apply()
            publish(next)
            true
        }
    } == true

    private fun publish(document: PenPalsDocument) {
        _stored.value = document
        _ownNickname.value = document.ownNickname?.value.orEmpty()
    }

    private companion object {
        const val PREFS_NAME = "pen_pals"
        const val KEY_DOCUMENT = "document"
        const val KEY_UNSENT = "unsent"
    }
}

/** [person]'s values, carried from the class table they were imported as, stamped at [stamp]; the document's own stay. */
private fun PenPalsDocument.carrying(person: ImportedPerson, people: List<ImportedPerson>, stamp: DocumentStamp): PenPalsDocument {
    val entry = penPals[PenPalsDocument.key(person.id)]
    var next = this
    if (entry?.nickname == null) {
        next = next.withNickname(if (person.nickname == person.defaultNickname) "" else person.nickname, person.id, stamp)
    }
    if (entry?.section == null) next = next.withSection(person.placement.stored, person.id, stamp)
    val orderAt = next.order?.at?.instant
    if (orderAt == null || orderAt < stamp.instant) next = next.withOrderOf(people, stamp)
    return next
}
