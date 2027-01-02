package org.ntust.app.tigerduck.push

import com.google.gson.JsonObject

/** One namespace of the backend's settings documents, compared and swapped by revision as it does. */
internal class DocumentServer : SettingsDocumentTransport {
    var stored: SettingsDocumentEnvelope<JsonObject>? = null
    var reads = 0
    val writes = mutableListOf<JsonObject>()

    /** Runs before a write is taken, once: another device's, in between. */
    var beforeWrite: (() -> Unit)? = null

    override suspend fun read(): SettingsDocumentEnvelope<JsonObject>? {
        reads++
        return stored
    }

    override suspend fun write(document: JsonObject, baseRevision: Long?, isCurrent: () -> Boolean): SettingsWriteResult<JsonObject> {
        if (!isCurrent()) return SettingsWriteResult.Abandoned
        beforeWrite?.also { beforeWrite = null }?.invoke()
        stored?.takeIf { it.revision != baseRevision }?.let { return SettingsWriteResult.Conflict(it) }
        writes += document.deepCopy()
        val revision = (stored?.revision ?: 0) + 1
        stored = SettingsDocumentEnvelope(document.deepCopy(), revision)
        return SettingsWriteResult.Written(revision)
    }
}
