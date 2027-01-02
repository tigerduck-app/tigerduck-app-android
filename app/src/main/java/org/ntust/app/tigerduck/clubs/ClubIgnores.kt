package org.ntust.app.tigerduck.clubs

import com.google.gson.JsonParser
import java.time.LocalDate

/**
 * The ignored club activities as a build before 4.3 stored them, on that phone alone: a JSON object
 * of each activity's id to its day, `{"1234": "2026-11-05"}`, which [ClubSubscriptions] takes into
 * its document.
 */
internal object ClubIgnores {
    /** [json] as ids and days; an entry this build cannot read, or a file it cannot, is left out. */
    fun read(json: String?): Map<Int, String> {
        if (json.isNullOrEmpty()) return emptyMap()
        val entries = runCatching { JsonParser.parseString(json).asJsonObject.entrySet() }.getOrNull() ?: return emptyMap()
        val read = LinkedHashMap<Int, String>()
        for ((id, day) in entries) {
            val key = id.toIntOrNull() ?: continue
            val value = day.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString ?: continue
            if (runCatching { LocalDate.parse(value) }.isSuccess) read.putIfAbsent(key, value)
        }
        return read
    }
}
