// The pen pal routes' JSON, read through Gson's tree, never by reflection, as ClubModels reads
// the clubs' (so R8 renames nothing it reads and no keep rule is needed). Each answer reads as
// iOS's PenPalAPI decodes it: a field the contract requires, missing or of another type, makes the
// whole answer unreadable; an optional one reads as absent when missing or null; `paused` is false
// when missing, and a `paused_by` this build does not know is none. Unknown fields are ignored.

package org.ntust.app.tigerduck.penpal

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.IOException
import java.io.StringReader
import java.math.BigDecimal
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

internal object PenPalWire {

    /**
     * `GET pen-pals`. One pen pal that does not read makes the list unreadable, as on iOS, rather
     * than leaving it out: a list without it would read as that pairing having ended.
     */
    fun list(body: String): PenPalList = read(body) { root ->
        PenPalList(
            penPals = root.objects("pen_pals").map(::penPal),
            lastSharingDevice = root.optionalBoolean("last_sharing_device"),
            version = root.string("version"),
            receivedRequests = root.optionalStrings("received_requests")?.map { if (isId(it)) it.lowercase() else unreadable("received_requests") }.orEmpty(),
        )
    }

    /** A pairing's own answer: an accept or a `PATCH`. */
    fun penPal(body: String): ListedPenPal = read(body, ::penPal)

    fun classTable(body: String): PenPalClassTable = read(body) { root ->
        PenPalClassTable(
            terms = root.objects("terms").map { term ->
                PenPalClassTable.Term(
                    semester = term.string("semester"),
                    courses = term.objects("courses").map { PenPalClassTable.Course(it.string("course_no"), it.optionalString("color")) },
                )
            },
            version = root.string("version"),
        )
    }

    fun clubs(body: String): PenPalClubs = read(body) { root ->
        PenPalClubs(root.objects("clubs").map { PenPalClub(it.int("id"), it.optionalString("color")) }, root.string("version"))
    }

    fun assignments(body: String): PenPalAssignments = read(body) { root ->
        PenPalAssignments(
            assignments = root.objects("assignments").map {
                PenPalAssignment(
                    id = it.long("id"),
                    semester = it.string("semester"),
                    courseNo = it.string("course_no"),
                    title = it.string("title"),
                    dueAt = it.optionalInstant("due_at"),
                    cutoffAt = it.optionalInstant("cutoff_at"),
                    description = it.string("description"),
                    done = it.boolean("done"),
                )
            },
            version = root.string("version"),
        )
    }

    /** The requester's `look` and `ask`. */
    fun codeState(body: String): PenPalCodeState = read(body) { root ->
        PenPalCodeState(
            status = PenPalCodeState.Status.of(root.string("status")) ?: unreadable("status"),
            expiresAt = root.optionalInstant("expires_at"),
            student = root.optionalObject("student")?.let(::student),
            penPal = root.optionalObject("pen_pal")?.let(::penPal),
            persistent = root.optionalBoolean("persistent") ?: false,
        )
    }

    /** `pen-pals/link`, and the answer to its reset. */
    fun ownLink(body: String): OwnPenPalLink = read(body) { root -> OwnPenPalLink(root.string("link"), student(root.obj("student"))) }

    fun requests(body: String): PenPalRequestLists = read(body) { root ->
        PenPalRequestLists(
            received = root.objects("received").map {
                PenPalRequestLists.Received(it.uuid("id"), student(it), it.instant("received_at"), it.boolean("withdrawn"))
            },
            sent = root.objects("sent").map { PenPalRequestLists.Sent(student(it), it.instant("sent_at")) },
        )
    }

    /** The answer to a request by student ID: the pairing, when the other student had asked too. */
    fun sentRequest(body: String): ListedPenPal? = read(body) { root -> root.optionalObject("pen_pal")?.let(::penPal) }

    fun blocks(body: String): List<PenPalBlock> = read(body) { root ->
        root.objects("blocks").map { PenPalBlock(it.string("student_id"), it.optionalString("name")) }
    }

    /** `{"allow": {…}}`, naming only the switches [change] sets. */
    fun allowBody(change: PenPalAllowChange): JsonObject {
        val allow = JsonObject()
        change.latestClassTable?.let { allow.addProperty(LATEST_CLASS_TABLE, it) }
        change.pastClassTables?.let { allow.addProperty(PAST_CLASS_TABLES, it) }
        change.clubs?.let { allow.addProperty(CLUBS, it) }
        change.assignments?.let { allow.addProperty(ASSIGNMENTS, it) }
        return JsonObject().apply { add("allow", allow) }
    }

    /** `{"code": …}`: a code travels only in a body. */
    fun codeBody(code: String): JsonObject = JsonObject().apply { addProperty("code", code) }

    /** `{"student_id": …}`: a student ID travels only in a body too. [block] is sent when given. */
    fun studentBody(studentId: String, block: Boolean? = null): JsonObject = JsonObject().apply {
        addProperty("student_id", studentId)
        block?.let { addProperty("block", it) }
    }

    fun reportBody(report: PenPalReport): JsonObject = studentBody(report.studentId).apply {
        addProperty("reason", report.reason.wire)
        addProperty("details", report.details)
        addProperty("block", report.block)
    }

    private fun penPal(json: JsonObject) = ListedPenPal(
        id = json.uuid("id"),
        studentId = json.string("student_id"),
        name = json.optionalString("name"),
        pairedAt = json.instant("paired_at"),
        allowsMe = allows(json.obj("allows_me")),
        iAllow = allows(json.obj("i_allow")),
        paused = json.optionalBoolean("paused") ?: false,
        // As iOS reads it: any value but a known name, a wrong type included, is none.
        pausedBy = PausedBy.of(json.get("paused_by")?.takeIf { it.isString() }?.asString),
        versions = json.optionalObject("versions")?.let {
            PenPalVersions(it.string("class_table"), it.string(CLUBS), it.string(ASSIGNMENTS))
        },
        moodleUserId = json.optionalInt("moodle_user_id"),
        pairedByMe = json.optionalBoolean("paired_by_me"),
    )

    /** A backend before 4.27.0 holds a single switch that shares every term. */
    private fun allows(json: JsonObject): PenPalAllows {
        val everyTerm = json.optionalBoolean(LIVE_CLASS_TABLE) ?: false
        return PenPalAllows(
            latestClassTable = json.optionalBoolean(LATEST_CLASS_TABLE) ?: everyTerm,
            pastClassTables = json.optionalBoolean(PAST_CLASS_TABLES) ?: everyTerm,
            clubs = json.boolean(CLUBS),
            assignments = json.boolean(ASSIGNMENTS),
        )
    }

    private fun student(json: JsonObject) =
        PenPalStudent(json.string("student_id"), json.optionalString("name"), json.optionalInt("moodle_user_id"))

    private const val LIVE_CLASS_TABLE = "live_class_table"
    private const val LATEST_CLASS_TABLE = "latest_class_table"
    private const val PAST_CLASS_TABLES = "past_class_tables"
    private const val CLUBS = "clubs"
    private const val ASSIGNMENTS = "assignments"

    /** A pairing's or a code's id: a UUID, as iOS decodes it, in lower case; anything else is unreadable. */
    private val UUID_FORM = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")

    /** Whether [text] is a pairing's or a code's id, a UUID in either case. */
    fun isId(text: String): Boolean = UUID_FORM.matches(text)

    // --- Reading the tree ---

    private fun <T> read(body: String, decode: (JsonObject) -> T): T {
        val root = try {
            // Strict, as iOS's parser is: parseString would take unquoted or single-quoted values,
            // comments and other separators as JSON.
            JsonReader(StringReader(body)).use { reader ->
                reader.strictness = Strictness.STRICT
                JsonParser.parseReader(reader).also { if (reader.peek() != JsonToken.END_DOCUMENT) throw PenPalUnreadableException("not JSON") }
            }
        } catch (e: RuntimeException) {
            throw PenPalUnreadableException("not JSON")
        } catch (e: IOException) {
            throw PenPalUnreadableException("not JSON")
        }
        if (!root.isJsonObject) throw PenPalUnreadableException("not a JSON object")
        return try {
            decode(root.asJsonObject)
        } catch (e: UnreadableField) {
            throw PenPalUnreadableException("unreadable ${e.key}")
        }
    }

    /** A field missing, null where it may not be, or of another type. Carries the key, never the value. */
    private class UnreadableField(val key: String) : RuntimeException(null, null, false, false)

    private fun unreadable(key: String): Nothing = throw UnreadableField(key)

    private fun JsonElement.isString() = isJsonPrimitive && asJsonPrimitive.isString

    /** The value at [key], or null when it is missing or a JSON null. */
    private fun JsonObject.present(key: String): JsonElement? = get(key)?.takeUnless { it.isJsonNull }

    private fun JsonObject.optionalString(key: String): String? =
        present(key)?.let { if (it.isString()) it.asString else unreadable(key) }

    private fun JsonObject.string(key: String): String = optionalString(key) ?: unreadable(key)

    private fun JsonObject.optionalBoolean(key: String): Boolean? = present(key)?.let {
        if (it.isJsonPrimitive && it.asJsonPrimitive.isBoolean) it.asBoolean else unreadable(key)
    }

    private fun JsonObject.boolean(key: String): Boolean = optionalBoolean(key) ?: unreadable(key)

    /** A JSON number; one that is not whole, or past the range asked, is unreadable to the caller. */
    private fun JsonObject.number(key: String): BigDecimal {
        val value = present(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber } ?: unreadable(key)
        return runCatching { value.asBigDecimal }.getOrNull() ?: unreadable(key)
    }

    private fun JsonObject.int(key: String): Int = runCatching { number(key).intValueExact() }.getOrNull() ?: unreadable(key)

    private fun JsonObject.optionalInt(key: String): Int? = present(key)?.let { int(key) }

    private fun JsonObject.optionalStrings(key: String): List<String>? = present(key)?.let { value ->
        if (!value.isJsonArray) unreadable(key)
        value.asJsonArray.map { if (it.isString()) it.asString else unreadable(key) }
    }

    private fun JsonObject.long(key: String): Long = runCatching { number(key).longValueExact() }.getOrNull() ?: unreadable(key)

    private fun JsonObject.optionalInstant(key: String): Instant? = optionalString(key)?.let {
        try {
            OffsetDateTime.parse(it, DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant()
        } catch (e: DateTimeParseException) {
            unreadable(key)
        }
    }

    private fun JsonObject.instant(key: String): Instant = optionalInstant(key) ?: unreadable(key)

    private fun JsonObject.uuid(key: String): String = string(key).takeIf(::isId)?.lowercase() ?: unreadable(key)

    private fun JsonObject.optionalObject(key: String): JsonObject? =
        present(key)?.let { if (it.isJsonObject) it.asJsonObject else unreadable(key) }

    private fun JsonObject.obj(key: String): JsonObject = optionalObject(key) ?: unreadable(key)

    private fun JsonObject.objects(key: String): List<JsonObject> {
        val array = present(key)?.takeIf { it.isJsonArray }?.asJsonArray ?: unreadable(key)
        return array.map { if (it.isJsonObject) it.asJsonObject else unreadable(key) }
    }
}
