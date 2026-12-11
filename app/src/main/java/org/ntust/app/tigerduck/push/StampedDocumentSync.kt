// A settings document whose values each carry the time they were set (`GET/PUT …/settings/
// {namespace}`), the way the `notification` document syncs: through SettingsDocumentApiClient,
// with the sign-in each request carries, compare-and-swap on the revision read, and a 409 merged
// with the copy it carries. Unlike the notification document there is no three-way merge: every
// value carries its own stamp, so a push and a pull are one step, as on iOS (StampedDocument.swift,
// the Apple repo's docs/decisions/0030).

package org.ntust.app.tigerduck.push

import com.google.gson.JsonObject
import org.ntust.app.tigerduck.shared.account.SignIn

/** One stamped document's namespace, its JSON, read and written through Gson's tree, and its merge. */
interface StampedDocumentCodec<D> {
    val namespace: String

    /** A value another writer left unreadable, or without its time, reads as absent; `{}` is the empty document. */
    fun read(root: JsonObject): D

    fun json(document: D): JsonObject

    /** Every value takes the side that set it later; a tie keeps the server's ([later]). */
    fun merged(local: D, server: D): D
}

/**
 * Merges [local] with the server's copy value by value ([StampedDocumentCodec.merged]) and writes
 * the result when it differs from what the server holds, with the server's revision; a 409 is
 * merged once more with the newer copy it carries. The write splices the merged values over the
 * document read ([merging]), so keys this build does not know survive. Returns the document the
 * server holds once the merge is on it, or null when [mayWrite] turned false before a write or the
 * write was abandoned. Two 409s in a row throw, and the run is owed.
 */
internal suspend fun <D> syncStampedDocument(
    local: D,
    codec: StampedDocumentCodec<D>,
    transport: SettingsDocumentTransport,
    mayWrite: () -> Boolean,
): D? {
    var current = transport.read()
    repeat(2) {
        val server = codec.read(current?.document ?: JsonObject())
        val merged = codec.merged(local = local, server = server)
        if (merged == server) return merged
        if (!mayWrite()) return null
        val written = merging(codec.json(merged), into = current?.document ?: JsonObject())
        when (val answer = transport.write(written, current?.revision, mayWrite)) {
            is SettingsWriteResult.Written -> return merged
            is SettingsWriteResult.Conflict -> current = answer.server
            SettingsWriteResult.Abandoned -> return null
        }
    }
    // Two 409s in a row: the run is owed, and the next one tries again.
    throw SettingsDocumentApiException("write ${codec.namespace}: conflict not resolved")
}

/** The requests of the [namespace] document, each carrying the sign-in given. */
internal fun settingsDocuments(client: SettingsDocumentApiClient, namespace: String): (SignIn) -> SettingsDocumentTransport =
    { signIn ->
        object : SettingsDocumentTransport {
            override suspend fun read(): SettingsDocumentEnvelope<JsonObject>? =
                client.read(namespace, signIn, JsonObject::class.java)

            override suspend fun write(
                document: JsonObject,
                baseRevision: Long?,
                isCurrent: () -> Boolean,
            ): SettingsWriteResult<JsonObject> =
                client.write(namespace, document, baseRevision, signIn, JsonObject::class.java, isCurrent)
        }
    }
