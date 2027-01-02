package org.ntust.app.tigerduck.display

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import org.ntust.app.tigerduck.push.DocumentStamp
import org.ntust.app.tigerduck.push.Stamped
import org.ntust.app.tigerduck.push.StampedDocumentCodec

/**
 * The `home_layout` settings document: Home's sections and the bottom bar's tabs, each whole with
 * the time it was set and the number of the format that wrote it (iOS's HomeLayoutDocument.swift):
 * `{"layout": {"value": [{"id": "today-courses", "type": "todayCourses", "visible": true,
 * "shortcuts": [{"id": "1", "feature": "gpa", "size": "small"}]}], "format": 1, "at": "…"},
 * "tabs": {"value": ["home", "classTable"], "format": 1, "at": "…"}}`.
 */
data class HomeLayoutDocument(val parts: Map<Part, Held> = emptyMap()) {
    enum class Part(val wire: String) { LAYOUT("layout"), TABS("tabs") }

    sealed interface Held {
        /** A value this build reads, as it came, so that what it does not know of it stays. */
        data class Read(val value: JsonArray, val format: Int, val at: DocumentStamp) : Held

        /** An entry this build cannot read, whole as it came: a newer format's, or one whose value is not the part's. */
        data class Foreign(val entry: JsonObject) : Held
    }

    val stamps: List<DocumentStamp> get() = parts.values.mapNotNull { (it as? Held.Read)?.at }

    /** [part]'s value, or null when there is none this build can read. */
    fun readable(part: Part): JsonArray? = (parts[part] as? Held.Read)?.value

    fun with(part: Part, stamped: Stamped<JsonArray>): HomeLayoutDocument =
        HomeLayoutDocument(parts + (part to Held.Read(stamped.value, FORMAT, stamped.at)))

    companion object {
        /** The format this build writes, and the newest it reads. */
        const val FORMAT = 1
    }
}

internal object HomeLayoutCodec : StampedDocumentCodec<HomeLayoutDocument> {
    override val namespace: String = "home_layout"

    override fun read(root: JsonObject): HomeLayoutDocument = HomeLayoutDocument(
        buildMap {
            for (part in HomeLayoutDocument.Part.entries) {
                root.get(part.wire)?.takeIf { it.isJsonObject }?.asJsonObject?.let { held(part, it) }?.let { put(part, it) }
            }
        },
    )

    /**
     * An entry without a format, or one of a format this build reads that lacks its value or time,
     * reads as absent. A format that is not a whole number counts as a newer one.
     */
    private fun held(part: HomeLayoutDocument.Part, entry: JsonObject): HomeLayoutDocument.Held? {
        val format = entry.get("format")?.let { it.wholeNumberOrNull() ?: Int.MAX_VALUE } ?: return null
        if (format > HomeLayoutDocument.FORMAT) return HomeLayoutDocument.Held.Foreign(entry)
        val value = entry.get("value") ?: return null
        val at = entry.stamp() ?: return null
        val reads = when (part) {
            HomeLayoutDocument.Part.LAYOUT -> HomeLayoutWire.sections(value) != null
            HomeLayoutDocument.Part.TABS -> HomeLayoutWire.tabNames(value) != null
        }
        return if (reads) HomeLayoutDocument.Held.Read(value.asJsonArray, format, at) else HomeLayoutDocument.Held.Foreign(entry)
    }

    private fun JsonElement.wholeNumberOrNull(): Int? = takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
        ?.let { runCatching { it.asBigDecimal.intValueExact() }.getOrNull() }

    override fun json(document: HomeLayoutDocument): JsonObject = JsonObject().apply {
        document.parts.forEach { (part, held) ->
            add(part.wire, when (held) {
                is HomeLayoutDocument.Held.Foreign -> held.entry
                is HomeLayoutDocument.Held.Read -> JsonObject().apply {
                    add("value", held.value)
                    addProperty("format", held.format)
                    addProperty("at", held.at.text)
                }
            })
        }
    }

    /**
     * The later one wins whole, a tie the server's. An entry this build cannot read stays, whatever
     * its time: writing over it would lose what the other build put there.
     */
    override fun merged(local: HomeLayoutDocument, server: HomeLayoutDocument): HomeLayoutDocument = HomeLayoutDocument(
        buildMap {
            for (part in HomeLayoutDocument.Part.entries) {
                val mine = local.parts[part] as? HomeLayoutDocument.Held.Read
                val theirs = server.parts[part]
                val later = when {
                    mine == null || theirs is HomeLayoutDocument.Held.Foreign -> theirs
                    theirs is HomeLayoutDocument.Held.Read && !mine.at.instant.isAfter(theirs.at.instant) -> theirs
                    else -> mine
                }
                later?.let { put(part, it) }
            }
        },
    )

    /** With this phone's own in place of each part it cannot read, or none. */
    override fun kept(document: HomeLayoutDocument, own: HomeLayoutDocument): HomeLayoutDocument = HomeLayoutDocument(
        buildMap {
            for ((part, held) in document.parts) {
                val kept = if (held is HomeLayoutDocument.Held.Read) held else own.parts[part] as? HomeLayoutDocument.Held.Read
                kept?.let { put(part, it) }
            }
        },
    )
}
