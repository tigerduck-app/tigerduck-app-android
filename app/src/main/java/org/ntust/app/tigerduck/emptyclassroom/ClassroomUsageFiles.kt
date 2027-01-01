package org.ntust.app.tigerduck.emptyclassroom

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.cache.atomicWrite
import java.io.File
import javax.inject.Inject

/**
 * The room days of [ClassroomUsageService] on the device, by day number, so a day opens at once in a
 * new process too. `DataCache.clearAllUserData` removes the file at a sign-out. Written out by hand:
 * a period's use is one of three kinds, which Gson cannot read back by type. Who booked a room is
 * never in it, as it is never kept at all ([RoomSlotUse.Booked]).
 */
class ClassroomUsageFiles internal constructor(private val file: File) {
    @Inject constructor(cache: DataCache) : this(cache.classroomUsageFile)

    /** Nothing for a file that is not there, or that another version of the app wrote another way. */
    fun load(): Map<Int, KeptUsage> = runCatching {
        if (!file.exists()) return emptyMap()
        val saved = JsonParser.parseString(file.readText()).asJsonObject
        if (saved["version"].asInt != VERSION) return emptyMap()
        saved["days"].asJsonObject.entrySet().associate { (day, kept) -> day.toInt() to keptUsage(kept.asJsonObject) }
    }.getOrDefault(emptyMap())

    /** Nothing is lost that cannot be read again, so a write that fails is left at that. */
    fun save(days: Map<Int, KeptUsage>) {
        val saved = JsonObject().apply {
            addProperty("version", VERSION)
            add("days", JsonObject().apply { days.forEach { (day, kept) -> add(day.toString(), json(kept)) } })
        }
        val _ = runCatching { atomicWrite(file, Gson().toJson(saved)) }
    }

    private fun json(kept: KeptUsage) = JsonObject().apply {
        addProperty("fetchedAt", kept.fetchedAtMs)
        add("buildings", JsonObject().apply { kept.usage.buildingNames.forEach { (code, name) -> addProperty(code, name) } })
        add("rooms", JsonObject().apply { kept.usage.rooms.forEach { room -> add(room.room, slots(room.slots)) } })
    }

    private fun slots(slots: List<RoomSlotUse>) = JsonArray().apply {
        slots.forEach { slot ->
            add(
                when (slot) {
                    RoomSlotUse.Free -> JsonNull.INSTANCE
                    RoomSlotUse.Booked -> JsonPrimitive(true)
                    is RoomSlotUse.Course -> JsonArray().apply { add(slot.name); add(slot.teacher) }
                },
            )
        }
    }

    private fun keptUsage(kept: JsonObject) = KeptUsage(
        usage = CampusUsage(
            rooms = kept["rooms"].asJsonObject.entrySet().map { (room, slots) -> RoomUsage(room, slots.asJsonArray.map(::slot)) },
            buildingNames = kept["buildings"].asJsonObject.entrySet().associate { (code, name) -> code to name.asString },
        ),
        fetchedAtMs = kept["fetchedAt"].asLong,
    )

    private fun slot(saved: JsonElement): RoomSlotUse = when {
        saved.isJsonNull -> RoomSlotUse.Free
        saved.isJsonArray -> RoomSlotUse.Course(saved.asJsonArray[0].asString, saved.asJsonArray[1].asString)
        else -> RoomSlotUse.Booked
    }

    private companion object {
        const val VERSION = 1
    }
}
