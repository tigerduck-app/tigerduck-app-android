package org.ntust.app.tigerduck.push

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.json.JSONArray

/** A settings document as the server holds it; a null [envelope] is one never written. */
data class DocumentCopy(val envelope: SettingsDocumentEnvelope<JsonObject>?)

/**
 * The settings documents a full sync's snapshot carries (`settings_documents`), which the stamped
 * documents sync from with no read of their own, as iOS's `SettingsDocument.inSnapshot`. A copy
 * older than the server's costs nothing: a write over it is refused and carries the newer one.
 */
data class SettingsDocumentsSnapshot(private val held: Map<String, DocumentCopy?>) {
    /** [namespace]'s document, or null when the snapshot cannot say, and it is read instead. */
    operator fun get(namespace: String): DocumentCopy? =
        if (namespace in held) held[namespace] else DocumentCopy(null)
}

/** The snapshot's documents by namespace, one this cannot read as null; null without the section. */
internal fun parseSettingsDocuments(rows: JSONArray?): SettingsDocumentsSnapshot? {
    rows ?: return null
    val held = HashMap<String, DocumentCopy?>()
    for (i in 0 until rows.length()) {
        val row = rows.optJSONObject(i) ?: continue
        val revision = nullableLong(row, "revision")
        val document = row.optJSONObject("document")
        held[row.optString("namespace")] = if (revision == null || document == null) {
            null
        } else {
            DocumentCopy(SettingsDocumentEnvelope(JsonParser.parseString(document.toString()).asJsonObject, revision))
        }
    }
    return SettingsDocumentsSnapshot(held)
}
