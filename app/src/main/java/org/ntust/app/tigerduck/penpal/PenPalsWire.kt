package org.ntust.app.tigerduck.penpal

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.ntust.app.tigerduck.penpal.PenPalsDocument.Entry
import org.ntust.app.tigerduck.push.DocumentStamp
import org.ntust.app.tigerduck.push.Stamped
import org.ntust.app.tigerduck.push.later

/**
 * The `pen_pals` document's JSON, read and written through Gson's tree, never by reflection, so R8
 * renames nothing it reads: `{"pen_pals": {"<pairing id>": {"nickname": "Ming", "nickname_at":
 * "…", "section": "rotation", "section_at": "…"}}, "order": {"ids": ["<pairing id>"], "at": "…"},
 * "own": {"nickname": "", "nickname_at": "…"}}`. A value of the wrong type, or without its time,
 * reads as absent, as the iPhone reads it (PenPalsDocument.swift), so another writer's mistake
 * cannot erase a choice. Pairing IDs are read in any letter case and written in lower case.
 */
object PenPalsWire {

    fun read(json: String?): PenPalsDocument {
        val root = json?.let { runCatching { JsonParser.parseString(it) }.getOrNull() }?.objectOrNull()
            ?: return PenPalsDocument()
        return read(root)
    }

    fun read(root: JsonObject): PenPalsDocument {
        val penPals = LinkedHashMap<String, Entry>()
        root.get("pen_pals")?.objectOrNull()?.entrySet()?.forEach { (id, value) ->
            val read = value.objectOrNull()?.let(::entry) ?: return@forEach
            if (read == Entry()) return@forEach
            // The same pairing under two spellings: each value from the one that set it later.
            val key = PenPalsDocument.key(id)
            val other = penPals[key]
            penPals[key] = Entry(nickname = later(read.nickname, other?.nickname), section = later(read.section, other?.section))
        }
        val own = root.get("own")?.objectOrNull()?.let { own -> stamped(own, "nickname", "nickname_at") }
        return PenPalsDocument(penPals, order(root), own)
    }

    /** The `order` both pen pal documents hold: pairing ids, whole with the time it was set. */
    internal fun order(root: JsonObject): Stamped<List<String>>? = root.get("order")?.objectOrNull()?.let { order ->
        val ids = order.get("ids")?.takeIf { it.isJsonArray }?.asJsonArray?.let(::texts)
        val at = order.stamp("at")
        if (ids != null && at != null) Stamped(ids.map(PenPalsDocument::key), at) else null
    }

    internal fun orderJson(order: Stamped<List<String>>): JsonObject = JsonObject().apply {
        addProperty("at", order.at.text)
        add("ids", JsonArray().apply { order.value.forEach { add(it) } })
    }

    /** The document as written, keys sorted. */
    fun json(document: PenPalsDocument): JsonObject = JsonObject().apply {
        document.order?.let { add("order", orderJson(it)) }
        document.ownNickname?.let { own ->
            add("own", JsonObject().apply { addProperty("nickname", own.value); addProperty("nickname_at", own.at.text) })
        }
        add("pen_pals", JsonObject().apply {
            document.penPals.entries.sortedBy { it.key }.forEach { (id, entry) ->
                add(id, JsonObject().apply {
                    entry.nickname?.let { addProperty("nickname", it.value); addProperty("nickname_at", it.at.text) }
                    entry.section?.let { addProperty("section", it.value); addProperty("section_at", it.at.text) }
                })
            }
        })
    }

    private fun entry(json: JsonObject) = Entry(
        nickname = stamped(json, "nickname", "nickname_at"),
        section = stamped(json, "section", "section_at"),
    )

    /** The text under [key] with the time under [atKey]; null when either is missing or not readable. */
    private fun stamped(json: JsonObject, key: String, atKey: String): Stamped<String>? {
        val value = json.get(key)?.stringOrNull() ?: return null
        return json.stamp(atKey)?.let { Stamped(value, it) }
    }

    /** A list of texts; one element of another type makes the whole list unreadable, as the iPhone decodes it. */
    private fun texts(array: JsonArray): List<String>? = array.map { it.stringOrNull() ?: return null }

    private fun JsonObject.stamp(key: String): DocumentStamp? = get(key)?.stringOrNull()?.let(DocumentStamp::read)

    private fun JsonElement.objectOrNull(): JsonObject? = takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonElement.stringOrNull(): String? = takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
}
