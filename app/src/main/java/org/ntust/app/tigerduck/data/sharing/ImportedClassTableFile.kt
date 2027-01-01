package org.ntust.app.tigerduck.data.sharing

import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonPrimitive
import org.ntust.app.tigerduck.data.model.ImportedClassTablesFileDto
import org.ntust.app.tigerduck.penpal.PausedBy
import org.ntust.app.tigerduck.penpal.PenPalAllows
import org.ntust.app.tigerduck.penpal.PenPalClub
import org.ntust.app.tigerduck.penpal.PenPalRecord
import org.ntust.app.tigerduck.penpal.PenPalVersions
import org.ntust.app.tigerduck.util.logSummary
import java.io.File
import java.io.IOException
import java.time.Instant

/**
 * The file [ImportedClassTableStore] keeps its people in (iOS `ImportedClassTableFile`): read
 * whole, and written whole to a temporary file that is then moved over the old one. Imported
 * class tables and pen pals share it, with the pen pal list's ETag, at one [FILE_VERSION].
 *
 * It keeps the pen pals decoded, so a value the backend already sent that only a later build reads
 * is not in it, and the ETag would answer that build's reads with a 304 for good
 * (tigerduck-backend#402). [appVersion] is kept with them: another build reads the people, but
 * neither the ETag nor the versions their class tables and clubs were read at, so its first run
 * reads all of it once more.
 */
internal class ImportedClassTableFile(private val appVersion: Int, locate: () -> File) {
    /** What a [load] found. */
    sealed interface Loaded {
        data object Missing : Loaded

        /** There, but not read or not decoded, as a later layout might not be: never written over. */
        data object Unreadable : Loaded

        class Contents(val owner: String?, val people: List<ImportedPerson>, val penPalsETag: String?) : Loaded
    }

    // Resolved on the I/O dispatcher, as the first read of the folder creates it.
    private val file by lazy(locate)
    private val gson = Gson()

    fun load(): Loaded {
        if (!file.exists()) return Loaded.Missing
        val text = try {
            file.readText()
        } catch (e: IOException) {
            Log.w(TAG, "Could not read the imported class tables: ${e.logSummary()}")
            return Loaded.Unreadable
        }
        return decoded(text) ?: Loaded.Unreadable.also {
            Log.w(TAG, "The imported class tables did not decode; the file is kept as it is")
        }
    }

    /** Null for a file this version did not write, as its people would not survive a save. */
    private fun decoded(text: String): Loaded.Contents? {
        val stored = try {
            gson.fromJson(text, ImportedClassTablesFileDto::class.java)
        } catch (_: JsonParseException) {
            null
        }
        if (stored == null || stored.version != FILE_VERSION) return null
        val people = stored.people?.map { it?.toPerson() ?: return null } ?: return null
        if (stored.penPalsReadBy == appVersion) return Loaded.Contents(stored.owner, people, stored.penPalsETag)
        return Loaded.Contents(stored.owner, people.map { it.copy(penPal = it.penPal?.unread()) }, penPalsETag = null)
    }

    /**
     * Writes [people] under [owner] with [penPalsETag] and says whether the file now holds them.
     * A caller publishes a change only after this, so the people on screen are always the ones a
     * relaunch reads back.
     */
    fun save(owner: String?, people: List<ImportedPerson>, penPalsETag: String?): Boolean {
        val readBy = appVersion.takeIf { penPalsETag != null || people.any { it.penPal != null } }
        val stored = ImportedClassTablesFileDto(FILE_VERSION, owner, people.map { it.toDto() }, penPalsETag, readBy)
        // Written whole and moved over the old file, so a crash mid-write leaves the last good one.
        val tmp = unfinishedWrite()
        return try {
            file.parentFile?.mkdirs()
            tmp.writeText(gson.toJson(stored))
            if (tmp.renameTo(file)) {
                true
            } else {
                Log.w(TAG, "Could not replace the imported class tables")
                tmp.delete()
                false
            }
        } catch (e: IOException) {
            Log.w(TAG, "Could not write the imported class tables: ${e.logSummary()}")
            tmp.delete()
            false
        }
    }

    /** Deletes the file, and the temporary one a write a process death cut short left, with the tables it held. */
    fun remove() {
        if (file.exists() && !file.delete()) Log.w(TAG, "Could not delete the imported class tables")
        unfinishedWrite().delete()
    }

    /** Where [save] writes before it renames the file into place. */
    private fun unfinishedWrite() = File(file.parentFile, "${file.name}.tmp")

    companion object {
        private const val TAG = "ImportedClassTables"
        private const val FILE_VERSION = 1

        /** A pen pal's record as the file keeps it, in Gson's tree; values that are null are left out. */
        fun penPalJson(record: PenPalRecord): JsonObject = JsonObject().apply {
            record.name?.let { addProperty("name", it) }
            addProperty("pairedAtMillis", record.pairedAt.toEpochMilli())
            add("allowsMe", allowsJson(record.allowsMe))
            add("iAllow", allowsJson(record.iAllow))
            addProperty("paused", record.paused)
            record.pausedBy?.let { addProperty("pausedBy", it.wire) }
            if (record.tableFromCode) addProperty("tableFromCode", true)
            record.moodleUserId?.let { addProperty("moodleUserId", it) }
            record.pairedByMe?.let { addProperty("pairedByMe", it) }
            record.listed?.let { listed ->
                add("listed", JsonObject().apply {
                    addProperty("classTable", listed.classTable)
                    addProperty("clubs", listed.clubs)
                    addProperty("assignments", listed.assignments)
                })
            }
            add("applied", JsonObject().apply {
                record.applied.classTable?.let { addProperty("classTable", it) }
                record.applied.clubs?.let { addProperty("clubs", it) }
            })
            add("clubs", JsonArray().apply {
                record.clubs.forEach { club ->
                    add(JsonObject().apply {
                        addProperty("id", club.id)
                        club.color?.let { addProperty("color", it) }
                    })
                }
            })
            add("colors", JsonObject().apply {
                record.colors.forEach { (semester, courses) ->
                    add(semester, JsonObject().apply { courses.forEach { (courseNo, hex) -> addProperty(courseNo, hex) } })
                }
            })
        }

        /**
         * A pen pal's record read from the file's tree. It must be an object with the pairing time
         * and both sides' switches: null otherwise, which leaves the whole file unread. Any other value
         * that is missing, or of a shape this build cannot read, reads as absent (iOS
         * PenPalRecord.swift:31-45), and clubs or colors that do not read lose the version they
         * were read at, so the next read takes them again.
         */
        fun penPal(element: JsonElement): PenPalRecord? {
            val json = element.takeIf { it.isJsonObject }?.asJsonObject ?: return null
            val pairedAt = json.primitive("pairedAtMillis")?.takeIf { it.isNumber }?.asString?.toLongOrNull() ?: return null
            val allowsMe = json.obj("allowsMe")?.allows() ?: return null
            val iAllow = json.obj("iAllow")?.allows() ?: return null
            val applied = json.obj("applied")
            val clubs = json.get("clubs")?.takeIf { it.isJsonArray }?.asJsonArray?.clubs()
            val colors = json.obj("colors")?.colors()
            return PenPalRecord(
                name = json.string("name"),
                pairedAt = Instant.ofEpochMilli(pairedAt),
                allowsMe = allowsMe,
                iAllow = iAllow,
                paused = json.primitive("paused")?.takeIf { it.isBoolean }?.asBoolean ?: false,
                pausedBy = PausedBy.of(json.string("pausedBy")),
                listed = json.obj("listed")?.versions(),
                applied = PenPalRecord.Applied(
                    classTable = applied?.string("classTable")?.takeIf { colors != null },
                    clubs = applied?.string("clubs")?.takeIf { clubs != null },
                ),
                clubs = clubs.orEmpty(),
                colors = colors.orEmpty(),
                tableFromCode = json.boolean("tableFromCode") ?: false,
                moodleUserId = json.primitive("moodleUserId")?.takeIf { it.isNumber }?.asString?.toIntOrNull(),
                pairedByMe = json.boolean("pairedByMe"),
            )
        }

        private fun allowsJson(allows: PenPalAllows) = JsonObject().apply {
            addProperty("latestClassTable", allows.latestClassTable)
            addProperty("pastClassTables", allows.pastClassTables)
            // What a build before the two reads, which drops the whole file without it.
            addProperty("liveClassTable", allows.sharesClassTables)
            addProperty("clubs", allows.clubs)
            addProperty("assignments", allows.assignments)
        }

        /** A file of an earlier build holds one switch that shares every term. */
        private fun JsonObject.allows(): PenPalAllows? {
            val everyTerm = boolean("liveClassTable")
            return PenPalAllows(
                latestClassTable = boolean("latestClassTable") ?: everyTerm ?: return null,
                pastClassTables = boolean("pastClassTables") ?: everyTerm ?: return null,
                clubs = boolean("clubs") ?: return null,
                assignments = boolean("assignments") ?: return null,
            )
        }

        private fun JsonObject.versions(): PenPalVersions? = PenPalVersions(
            classTable = string("classTable") ?: return null,
            clubs = string("clubs") ?: return null,
            assignments = string("assignments") ?: return null,
        )

        /** Null when any club does not read, as iOS reads the list whole or not at all. */
        private fun JsonArray.clubs(): List<PenPalClub>? = map { element ->
            val club = element.takeIf { it.isJsonObject }?.asJsonObject ?: return null
            val id = club.primitive("id")?.takeIf { it.isNumber }?.asString?.toIntOrNull() ?: return null
            val color = club.get("color")
            PenPalClub(id, if (color == null || color.isJsonNull) null else club.string("color") ?: return null)
        }

        private fun JsonObject.colors(): Map<String, Map<String, String>>? = entrySet().associate { (semester, courses) ->
            val byCourse = courses.takeIf { it.isJsonObject }?.asJsonObject ?: return null
            semester to byCourse.entrySet().associate { (courseNo, hex) ->
                courseNo to (hex.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString ?: return null)
            }
        }

        private fun JsonObject.obj(key: String): JsonObject? = get(key)?.takeIf { it.isJsonObject }?.asJsonObject

        private fun JsonObject.primitive(key: String): JsonPrimitive? = get(key)?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive

        private fun JsonObject.string(key: String): String? = primitive(key)?.takeIf { it.isString }?.asString

        private fun JsonObject.boolean(key: String): Boolean? = primitive(key)?.takeIf { it.isBoolean }?.asBoolean
    }
}
