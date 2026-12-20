// Reading Gson's tree for MoodleJson and MoodleMaterialsJson: a field of an unexpected type reads
// as missing, so a malformed row drops that field, not the answer.

package org.ntust.app.tigerduck.network.moodle

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import org.ntust.app.tigerduck.network.MoodleWebserviceError

internal fun JsonElement.objOrNull(): JsonObject? = if (isJsonObject) asJsonObject else null

internal fun JsonElement.arrayOrThrow(what: String): JsonArray =
    if (isJsonArray) asJsonArray else throw MoodleWebserviceError.MalformedResponse("$what not a list")

internal fun JsonObject.array(key: String): JsonArray? =
    get(key)?.takeIf { it.isJsonArray }?.asJsonArray

internal fun JsonArray?.orEmpty(): List<JsonElement> = this?.toList() ?: emptyList()

internal fun JsonObject.str(key: String): String? {
    val el = get(key) ?: return null
    if (!el.isJsonPrimitive) return null
    return el.asString
}

internal fun JsonObject.long(key: String): Long? {
    val el = get(key) ?: return null
    if (!el.isJsonPrimitive) return null
    return runCatching { el.asLong }.getOrNull()
        ?: el.asString.toDoubleOrNull()?.toLong()
}

internal fun JsonObject.int(key: String): Int? = long(key)?.toInt()

internal fun JsonObject.double(key: String): Double? {
    val el = get(key) ?: return null
    if (!el.isJsonPrimitive) return null
    return runCatching { el.asDouble }.getOrNull()
}

internal fun JsonObject.bool(key: String): Boolean? {
    val el = get(key) ?: return null
    if (!el.isJsonPrimitive) return null
    val p = el.asJsonPrimitive
    return when {
        p.isBoolean -> p.asBoolean
        p.isNumber -> p.asInt != 0
        else -> p.asString.lowercase().let { it == "true" || it == "1" }
    }
}
