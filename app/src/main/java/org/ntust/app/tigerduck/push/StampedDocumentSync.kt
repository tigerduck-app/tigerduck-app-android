// A settings document whose values each carry the time they were set (`GET/PUT …/settings/
// {namespace}`), the way the `notification` document syncs: through SettingsDocumentApiClient,
// with the sign-in each request carries, compare-and-swap on the revision read, and a 409 merged
// with the copy it carries. Unlike the notification document there is no three-way merge: every
// value carries its own stamp, so a push and a pull are one step, as on iOS (StampedDocument.swift,
// the Apple repo's docs/decisions/0030).

package org.ntust.app.tigerduck.push

import com.google.gson.JsonObject
import org.ntust.app.tigerduck.shared.account.SignIn
import java.time.Instant

/** One stamped document's namespace, its JSON, read and written through Gson's tree, and its merge. */
interface StampedDocumentCodec<D> {
    val namespace: String

    /** A value another writer left unreadable, or without its time, reads as absent; `{}` is the empty document. */
    fun read(root: JsonObject): D

    fun json(document: D): JsonObject

    /** Every value takes the side that set it later; a tie keeps the server's ([later]). */
    fun merged(local: D, server: D): D

    /**
     * What this phone holds of a merged [document]: all of it, but for what it cannot read, which
     * stays on the server while the phone keeps what [own], the document it held, has there.
     */
    fun kept(document: D, own: D): D = document

    /**
     * The document without the values its own rule has expired by [now]. A write leaves them out and
     * takes them off the server, and nothing is written for them alone: two devices that disagree
     * on the date would otherwise write one in and out of the document in turn.
     */
    fun unexpired(document: D, now: Instant): D = document
}

/**
 * Merges [local] with the server's copy value by value ([StampedDocumentCodec.merged]) and writes
 * the result when it differs from what the server holds, with the server's revision; a 409 is
 * merged once more with the newer copy it carries. The write splices the merged values over the
 * document read ([merging]), so keys this build does not know survive, and takes out of it those
 * that expired ([StampedDocumentCodec.unexpired]). [held] is a full sync's copy, or null to read
 * the server's. Returns the document the
 * server holds once the merge is on it, or null when [mayWrite] turned false before a write or the
 * write was abandoned. Two 409s in a row throw, and the run is owed.
 */
internal suspend fun <D> syncStampedDocument(
    local: D,
    codec: StampedDocumentCodec<D>,
    transport: SettingsDocumentTransport,
    held: DocumentCopy? = null,
    now: Instant = Instant.now(),
    mayWrite: () -> Boolean,
): D? {
    var current = if (held != null) held.envelope else transport.read(mayWrite)
    repeat(2) {
        val server = codec.read(current?.document ?: JsonObject())
        val all = codec.merged(local = local, server = server)
        val merged = codec.unexpired(all, now)
        if (merged == codec.unexpired(server, now)) return merged
        if (!mayWrite()) return null
        val update = codec.json(merged)
        val written = removing(codec.json(all), notIn = update, from = merging(update, into = current?.document ?: JsonObject()))
        when (val answer = transport.write(written, current?.revision, mayWrite)) {
            is SettingsWriteResult.Written -> return merged
            is SettingsWriteResult.Conflict -> current = answer.server
            SettingsWriteResult.Abandoned -> return null
        }
    }
    // Two 409s in a row: the run is owed, and the next one tries again.
    throw SettingsDocumentApiException("write ${codec.namespace}: conflict not resolved")
}

/**
 * [from] without the keys [all] has and [notIn] lacks, at any depth of objects: such a key goes
 * whole, with the fields neither names. A key neither names stays, as does the rest of an entry
 * both name.
 */
internal fun removing(all: JsonObject, notIn: JsonObject, from: JsonObject): JsonObject {
    val result = JsonObject()
    for ((key, value) in from.entrySet()) {
        val before = all.get(key)
        val kept = notIn.get(key)
        when {
            before == null -> result.add(key, value)
            kept == null -> Unit
            before.isJsonObject && kept.isJsonObject && value.isJsonObject ->
                result.add(key, removing(before.asJsonObject, kept.asJsonObject, value.asJsonObject))
            else -> result.add(key, value)
        }
    }
    return result
}

/** The requests of the [namespace] document, each carrying the sign-in given. */
internal fun settingsDocuments(client: SettingsDocumentApiClient, namespace: String): (SignIn) -> SettingsDocumentTransport =
    { signIn ->
        object : SettingsDocumentTransport {
            override suspend fun read(): SettingsDocumentEnvelope<JsonObject>? =
                client.read(namespace, signIn, JsonObject::class.java)

            override suspend fun read(isCurrent: () -> Boolean): SettingsDocumentEnvelope<JsonObject>? =
                client.read(namespace, signIn, JsonObject::class.java, isCurrent)

            override suspend fun write(
                document: JsonObject,
                baseRevision: Long?,
                isCurrent: () -> Boolean,
            ): SettingsWriteResult<JsonObject> =
                client.write(namespace, document, baseRevision, signIn, JsonObject::class.java, isCurrent)
        }
    }
