// The `pen_pals_page` settings document (`GET/PUT …/settings/pen_pals_page`): the order of the pen
// pals page, apart from the class table list's, as iOS's PenPalsPageDocument.swift and
// PenPalsPageOrder.swift. It is no field of `pen_pals`, which released apps write back without the
// fields they do not know.

package org.ntust.app.tigerduck.penpal

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.auth.session.AccountScoped
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.demo.DemoPenPals
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.di.IoDispatcher
import org.ntust.app.tigerduck.push.DocumentStamp
import org.ntust.app.tigerduck.push.SettingsDocumentApiClient
import org.ntust.app.tigerduck.push.SettingsDocumentTransport
import org.ntust.app.tigerduck.push.Stamped
import org.ntust.app.tigerduck.push.StampedDocumentCodec
import org.ntust.app.tigerduck.push.StampedDocumentStore
import org.ntust.app.tigerduck.push.StampedDocumentSyncer
import org.ntust.app.tigerduck.push.StampedDocumentSyncing
import org.ntust.app.tigerduck.push.later
import org.ntust.app.tigerduck.push.settingsDocuments
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.sync.SyncPolicies
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/** `{"order": {"ids": ["<pairing id>"], "at": "2026-12-09T02:05:00.000Z"}}`; an order of another shape reads as absent. */
data class PenPalsPageDocument(val order: Stamped<List<String>>? = null)

internal object PenPalsPageCodec : StampedDocumentCodec<PenPalsPageDocument> {
    override val namespace: String = "pen_pals_page"

    override fun read(root: JsonObject): PenPalsPageDocument = PenPalsPageDocument(PenPalsWire.order(root))

    override fun json(document: PenPalsPageDocument): JsonObject =
        JsonObject().apply { document.order?.let { add("order", PenPalsWire.orderJson(it)) } }

    override fun merged(local: PenPalsPageDocument, server: PenPalsPageDocument): PenPalsPageDocument =
        PenPalsPageDocument(later(local.order, server.order))
}

/** The order of the pen pals page as this device holds it. An edit is marked unsent, except the demo's. */
@Singleton
class PenPalsPageOrder internal constructor(
    private val prefs: SharedPreferences,
    /** Whether a sign-in is the demo account's ([DemoPenPals.covers]). */
    private val covers: (SignIn) -> Boolean,
    private val now: () -> Instant = Instant::now,
) : AccountScoped, StampedDocumentStore<PenPalsPageDocument> {
    @Inject constructor(@ApplicationContext context: Context, demo: DemoPenPals) :
        this(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE), demo::covers)

    private val lock = Any()
    private val _stored = MutableStateFlow(
        prefs.getString(KEY_DOCUMENT, null)
            ?.let { text -> runCatching { JsonParser.parseString(text).asJsonObject }.getOrNull() }
            ?.let(PenPalsPageCodec::read) ?: PenPalsPageDocument(),
    )
    val stored: StateFlow<PenPalsPageDocument> = _stored.asStateFlow()

    override val hasUnsentChanges: Boolean get() = prefs.getBoolean(KEY_UNSENT, false)

    override fun toSend(): PenPalsPageDocument = _stored.value

    override suspend fun adopt(synced: PenPalsPageDocument, signIn: SignIn): Boolean {
        signIn.ifCurrent {
            synchronized(lock) {
                val merged = PenPalsPageCodec.merged(local = _stored.value, server = synced)
                keep(merged, unsent = hasUnsentChanges && merged != synced)
            }
        }
        return false
    }

    /**
     * Puts the page's pen pals in the order of [ids], over the pairings they leave out, which
     * another device of the student may hold. Returns whether the order changed.
     */
    fun set(ids: List<String>, people: List<ImportedPerson>, signIn: SignIn): Boolean = signIn.ifCurrent {
        synchronized(lock) {
            val before = _stored.value
            val keys = ids.map(PenPalsDocument::key)
            if (before.penPals(people).map { PenPalsDocument.key(it.id) } == keys) return@synchronized false
            val at = DocumentStamp.after(listOfNotNull(before.order?.at), now())
            keep(PenPalsPageDocument(Stamped(keys + before.order?.value.orEmpty().filter { it !in keys }, at)), unsent = !covers(signIn))
            true
        }
    } == true

    override fun forgetAccount() = synchronized(lock) {
        prefs.edit().remove(KEY_DOCUMENT).remove(KEY_UNSENT).apply()
        _stored.value = PenPalsPageDocument()
    }

    private fun keep(document: PenPalsPageDocument, unsent: Boolean) {
        prefs.edit().putString(KEY_DOCUMENT, PenPalsPageCodec.json(document).toString()).putBoolean(KEY_UNSENT, unsent).apply()
        _stored.value = document
    }

    private companion object {
        const val PREFS_NAME = "pen_pals_page"
        const val KEY_DOCUMENT = "document"
        const val KEY_UNSENT = "unsent"
    }
}

/** The pen pals among [people] in this order; ones never moved come last, by the time they paired. */
fun PenPalsPageDocument.penPals(people: List<ImportedPerson>): List<ImportedPerson> {
    val penPals = people.filter { it.penPal != null }
    val byKey = penPals.associateBy { PenPalsDocument.key(it.id) }
    return PenPalsDocument(order = order).ordered(PenPalsDocument.byPairing(penPals)).mapNotNull { byKey[it] }
}

/** Runs the `pen_pals_page` document's sync while TigerSync is on, as [PenPalsSyncer] runs the other one's. */
@Singleton
class PenPalsPageSyncer private constructor(
    syncer: StampedDocumentSyncer<PenPalsPageDocument>,
) : StampedDocumentSyncing by syncer {
    internal constructor(
        documents: (SignIn) -> SettingsDocumentTransport,
        order: suspend () -> PenPalsPageOrder,
        tigerSyncOn: () -> Boolean,
        scope: CoroutineScope,
    ) : this(StampedDocumentSyncer(documents, PenPalsPageCodec, { order() }, tigerSyncOn, scope))

    @Inject constructor(
        client: SettingsDocumentApiClient,
        order: dagger.Lazy<PenPalsPageOrder>,
        policies: SyncPolicies,
        @IoDispatcher io: CoroutineDispatcher,
        @ApplicationScope scope: CoroutineScope,
    ) : this(
        documents = settingsDocuments(client, PenPalsPageCodec.namespace),
        order = { withContext(io) { order.get() } },
        tigerSyncOn = { policies.current.tigerSyncOn },
        scope = scope,
    )
}
