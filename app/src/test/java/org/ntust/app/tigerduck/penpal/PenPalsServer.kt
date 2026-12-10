package org.ntust.app.tigerduck.penpal

import com.google.gson.JsonObject
import org.ntust.app.tigerduck.push.SettingsDocumentApiException
import org.ntust.app.tigerduck.push.SettingsDocumentEnvelope
import org.ntust.app.tigerduck.push.SettingsDocumentTransport
import org.ntust.app.tigerduck.push.SettingsWriteResult

/** The `pen_pals` settings document's server: what it holds, the requests it took, and reads that fail. */
internal class PenPalsServer : SettingsDocumentTransport {
    var stored: SettingsDocumentEnvelope<JsonObject>? = null
    var failReads = 0
    val requests = mutableListOf<String>()
    val writes = mutableListOf<JsonObject>()

    /** Holds [document] at [revision], as another device or the backend left it. */
    fun hold(document: JsonObject, revision: Long) {
        stored = SettingsDocumentEnvelope(document.deepCopy(), revision)
    }

    override suspend fun read(): SettingsDocumentEnvelope<JsonObject>? {
        requests += "GET"
        if (failReads > 0) { failReads--; throw SettingsDocumentApiException("read pen_pals failed: HTTP 500") }
        return stored?.let { SettingsDocumentEnvelope(it.document.deepCopy(), it.revision) }
    }

    override suspend fun write(document: JsonObject, baseRevision: Long?, isCurrent: () -> Boolean): SettingsWriteResult<JsonObject> {
        if (!isCurrent()) return SettingsWriteResult.Abandoned
        requests += "PUT"
        writes += document.deepCopy()
        val revision = (stored?.revision ?: 0) + 1
        stored = SettingsDocumentEnvelope(document.deepCopy(), revision)
        return SettingsWriteResult.Written(revision)
    }
}
