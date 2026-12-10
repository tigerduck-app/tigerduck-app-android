// The `pen_pals` settings document (`GET/PUT …/settings/pen_pals`): a stamped document
// ([org.ntust.app.tigerduck.push.syncStampedDocument]) beside the club document, as on iOS
// (StampedDocumentSyncs.swift).

package org.ntust.app.tigerduck.penpal

import com.google.gson.JsonObject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.di.IoDispatcher
import org.ntust.app.tigerduck.push.SettingsDocumentApiClient
import org.ntust.app.tigerduck.push.SettingsDocumentTransport
import org.ntust.app.tigerduck.push.StampedDocumentCodec
import org.ntust.app.tigerduck.push.StampedDocumentSyncer
import org.ntust.app.tigerduck.push.StampedDocumentSyncing
import org.ntust.app.tigerduck.push.settingsDocuments
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.sync.SyncPolicies
import javax.inject.Inject
import javax.inject.Singleton

/** The pen pals document's JSON ([PenPalsWire]) and merge ([PenPalsDocument.merged]). */
internal object PenPalsCodec : StampedDocumentCodec<PenPalsDocument> {
    override val namespace: String = PenPalsDocument.NAMESPACE

    override fun read(root: JsonObject): PenPalsDocument = PenPalsWire.read(root)

    override fun json(document: PenPalsDocument): JsonObject = PenPalsWire.json(document)

    override fun merged(local: PenPalsDocument, server: PenPalsDocument): PenPalsDocument =
        PenPalsDocument.merged(local = local, server = server)
}

/**
 * Runs the `pen_pals` document's sync for a sign-in while TigerSync is on, as iOS's
 * `StampedDocumentSyncer<PenPalPreferences>`: the stamped document's syncer
 * ([StampedDocumentSyncer]) over [PenPalPreferences]. Like the club document it has no 同步內容
 * switch of its own: [SyncPolicies]' master switch alone gates it, which is off on fdroid. Neither
 * sent nor read while it is off; an edit made meanwhile waits, marked unsent.
 *
 * Each run reads the list the document applies to first. The store is built on the I/O dispatcher
 * the first time a run asks for it, as it reads its stored copy.
 */
@Singleton
class PenPalsSyncer private constructor(
    syncer: StampedDocumentSyncer<PenPalsDocument>,
) : StampedDocumentSyncing by syncer {
    internal constructor(
        /** The document's requests, each carrying the sign-in given here. */
        documents: (SignIn) -> SettingsDocumentTransport,
        /** The store, asked for by each run and check on [scope]. */
        preferences: suspend () -> PenPalPreferences,
        tigerSyncOn: () -> Boolean,
        scope: CoroutineScope,
    ) : this(StampedDocumentSyncer(documents, PenPalsCodec, { preferences().withListLoaded() }, tigerSyncOn, scope))

    @Inject constructor(
        client: SettingsDocumentApiClient,
        preferences: dagger.Lazy<PenPalPreferences>,
        policies: SyncPolicies,
        @IoDispatcher io: CoroutineDispatcher,
        @ApplicationScope scope: CoroutineScope,
    ) : this(
        documents = settingsDocuments(client, PenPalsDocument.NAMESPACE),
        preferences = { withContext(io) { preferences.get() } },
        tigerSyncOn = { policies.current.tigerSyncOn },
        scope = scope,
    )
}
