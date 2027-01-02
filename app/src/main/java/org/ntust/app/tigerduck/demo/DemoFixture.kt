package org.ntust.app.tigerduck.demo

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.data.model.CalendarEvent
import org.ntust.app.tigerduck.network.model.BulletinSummary
import org.ntust.app.tigerduck.network.model.PortalCategory
import org.ntust.app.tigerduck.network.model.PortalLink
import org.ntust.app.tigerduck.penpal.PenPalAllows
import org.ntust.app.tigerduck.penpal.PenPalClub
import org.ntust.app.tigerduck.penpal.PenPalRequestLists
import org.ntust.app.tigerduck.penpal.PenPalStudent
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.time.TaipeiClock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeParseException
import java.util.Date

/**
 * A made-up student, read from the hand-written `assets/demo.json`.
 *
 * The file is deliberately not the on-disk cache format. This builds real
 * [Course] / [Assignment] objects and the caller hands them to `DataCache`,
 * so the bytes that land in the cache files come from the app's own Gson and
 * model classes — writing those files directly would mean re-deriving a
 * format that has already caused two shipped upgrade crashes.
 *
 * Parsed with Gson's tree API rather than `org.json`, which is only a stub
 * under this module's plain-JVM unit tests. A section the file leaves out
 * reads as null rather than empty, so a caller can tell "none" from "absent". Its dates are read as
 * written: [DemoDates] moves the file's next to today before it gets here.
 */
data class DemoFixture(
    val studentId: String?,
    /** The student's department, as the school names it. */
    val department: String? = null,
    val schoolPassword: String?,
    val libraryPassword: String?,
    val libraryQrContent: String?,
    val libraryFakeSignedIn: Boolean,
    val courses: List<Course>?,
    val assignments: List<Assignment>?,
    val bulletins: List<BulletinSummary>?,
    val calendar: List<CalendarEvent>?,
    /** The courses' Moodle content; see [DemoMoodle]. */
    val moodle: DemoMoodle?,
    /**
     * Made-up classmates whose class tables the demo account has imported, as from their share
     * codes, so someone else's class table and the switcher show without a server.
     */
    val classmates: List<Classmate>? = null,
    /** The course-change feed's rows, each on its coming weekday; see [DemoFeatures]. */
    val courseChanges: List<DemoCourseChange>? = null,
    /** The transcript of the terms before the current one. */
    val scores: DemoScores? = null,
    /** Clubs of the directory, shown in memory only, and their activities on their coming weekdays. */
    val clubs: List<DemoClub>? = null,
    /**
     * The Information System's services as the school's portal lists them, by the language of its
     * page, [LANG_ZH] and [LANG_EN] both whatever language is read: the page searches the other too.
     */
    val informationSystem: Map<String, List<PortalLink>>? = null,
    /** The demo account's pen pals, paired on this device alone; see [DemoPenPals]. */
    val penPals: List<PenPal>? = null,
    /** The pen pal requests that wait on either side, on no backend; see [DemoAccount]. */
    val penPalRequests: PenPalRequestLists? = null,
    /** The student's name, as their transcript has it. */
    val name: String? = null,
) {
    data class Classmate(val studentId: String, val nickname: String, val courses: List<Course>)

    /**
     * A made-up pen pal (iOS `DemoFixture.PenPal`): the school's [name] for them, the class table
     * they share, each course in its owner's color ([Course.customColorHex]), the clubs they share
     * and their assignments, all as the backend would serve them. Null [courses] share no class
     * table, and null allows are every switch on.
     */
    data class PenPal(
        val studentId: String,
        val name: String,
        /** The name the demo student gave them; null for the default one. */
        val nickname: String?,
        /** Where the switcher lists their class table, by the names the class table list keeps. */
        val placement: String?,
        val pairedAt: Instant?,
        /** Who paused it, as the backend says it; null while nobody did. */
        val pausedBy: String?,
        val allowsMe: PenPalAllows?,
        val iAllow: PenPalAllows?,
        val courses: List<Course>?,
        val clubs: List<PenPalClub>,
        val assignments: List<Assignment>,
        /** Whether the demo student's own step made the pairing; null where the file does not say. */
        val pairedByMe: Boolean? = null,
    ) {
        /** [due] is null for a time the file writes in no form [parseLocal] reads. */
        data class Assignment(val id: Long, val courseNo: String, val title: String, val due: Instant?, val description: String)
    }

    /**
     * Whether a school sign-in attempt names this account: the student ID
     * compared the way `AuthService.login` normalizes it, the school password
     * exactly. A file missing either never matches, so an empty field cannot
     * open it.
     */
    fun matches(studentId: String, password: String): Boolean =
        credentialsMatch(studentId, password, schoolPassword)

    /** The same check for the library sign-in, against the library password. */
    fun matchesLibrary(username: String, password: String): Boolean =
        credentialsMatch(username, password, libraryPassword)

    private fun credentialsMatch(studentId: String, password: String, expected: String?): Boolean {
        val id = this.studentId?.trim()?.uppercase().orEmpty()
        val pw = expected.orEmpty()
        return id.isNotEmpty() && pw.isNotEmpty() &&
            studentId.trim().uppercase() == id && password == pw
    }

    companion object {
        const val LANG_ZH = "zh"
        const val LANG_EN = "en"

        private val ZONE: ZoneId = TaipeiClock.zone
        private val COMPACT_OFFSET = Regex("""([+-]\d{2})(\d{2})$""")

        /**
         * [lang] picks which half of every `{"zh": …, "en": …}` pair to read.
         * What is read lands in the caches as plain strings, so it is resolved
         * once, here; a later language switch needs the file parsed again.
         *
         * Throws when [json] is not a JSON object. A malformed entry inside
         * one is skipped instead, so one typo does not cost the whole file.
         */
        fun parse(json: String, lang: String): DemoFixture {
            val root = JsonParser.parseString(json).asJsonObject
            val qr = root.obj("libraryQr")
            val moodle = DemoMoodleFixture.parse(root, lang)
            return DemoFixture(
                studentId = root.str("studentId"),
                department = root.str("department"),
                schoolPassword = root.str("school-password"),
                libraryPassword = root.str("library-password"),
                libraryQrContent = qr?.str("content"),
                libraryFakeSignedIn = qr?.bool("fakeLoggedIn", true) ?: false,
                courses = root.list("courses") { o, _ -> parseCourse(o, lang) },
                assignments = root.list("assignments") { o, _ -> parseAssignment(o, lang) }?.let { DemoMoodleFixture.onMoodle(it, moodle) },
                bulletins = root.list("bulletins") { o, i -> parseBulletin(o, i) },
                calendar = root.list("calendar") { o, i -> parseCalendarEvent(o, i) },
                moodle = moodle,
                classmates = root.list("classmates") { o, _ -> parseClassmate(o, lang) },
                courseChanges = DemoFeatures.parseCourseChanges(root),
                scores = DemoFeatures.parseScores(root, lang),
                clubs = DemoFeatures.parseClubs(root, lang),
                informationSystem = root.arr("informationSystem")?.let {
                    listOf(LANG_ZH, LANG_EN).associateWith { page -> root.list("informationSystem") { o, _ -> parsePortalLink(o, page) }.orEmpty() }
                },
                penPals = root.list("penPals") { o, _ -> parsePenPal(o, lang) },
                penPalRequests = root.obj("penPalRequests")?.let { parsePenPalRequests(it, lang) },
                name = root.obj("scores")?.let { localized(it, "student", lang) }?.ifBlank { null },
            )
        }

        /**
         * Reads a field that is either a plain string or a `{"zh", "en"}`
         * pair. Missing the requested language falls back to the other one
         * rather than to blank: a name in the wrong language is obvious on
         * sight, while a blank cell just looks like a bug in the app.
         */
        private fun localized(json: JsonObject, key: String, lang: String): String {
            val pair = json.obj(key) ?: return json.str(key).orEmpty()
            pair.str(lang)?.let { return it }
            return pair.str(if (lang == LANG_ZH) LANG_EN else LANG_ZH).orEmpty()
        }

        /**
         * Built through [Course.fromSchedule] rather than the constructor so
         * the weekday/period map is encoded to `scheduleJson` exactly the way
         * the network layer encodes it.
         */
        private fun parseCourse(json: JsonObject, lang: String): Course? {
            val courseNo = json.str("courseNo") ?: return null
            val schedule = json.obj("schedule")?.entrySet()?.mapNotNull { (key, value) ->
                val weekday = key.toIntOrNull() ?: return@mapNotNull null
                val periods = (value as? JsonArray)?.mapNotNull { it.primitiveString() }
                    ?: return@mapNotNull null
                weekday to periods
            }?.toMap().orEmpty()
            val classroomMap = json.obj("classroomMap")?.entrySet()
                ?.mapNotNull { (key, value) -> value.primitiveString()?.let { key to it } }
                ?.toMap().orEmpty()
            return Course.fromSchedule(
                courseNo = courseNo,
                courseName = localized(json, "name", lang),
                instructor = localized(json, "instructor", lang),
                credits = json.float("credits", 0f),
                classroom = json.str("classroom").orEmpty(),
                schedule = schedule,
                classroomMap = classroomMap,
            ).copy(customColorHex = json.str("colorHex"))
        }

        /**
         * One service on the portal's page in [lang]: its category by the portal's id, its name and its
         * address, either one a `{"zh", "en"}` pair where the two pages differ. Skipped without a
         * category the portal has, a name or an address.
         */
        private fun parsePortalLink(json: JsonObject, lang: String): PortalLink? {
            val category = json.str("category")
                ?.let(PortalCategory::fromServiceId)
                ?: return null
            val name = localized(json, "name", lang).ifBlank { return null }
            val url = localized(json, "url", lang).ifBlank { return null }
            return PortalLink(category, name, url)
        }

        /** Skipped without a student ID or a nickname, which an imported person always has. */
        private fun parseClassmate(json: JsonObject, lang: String): Classmate? {
            val studentId = json.str("studentId")?.trim()?.uppercase() ?: return null
            val nickname = localized(json, "nickname", lang).ifBlank { return null }
            val courses = json.list("courses") { o, _ -> parseCourse(o, lang) }.orEmpty()
            return Classmate(studentId, nickname, courses)
        }

        /** Null without a student ID or a name, which the backend's list always gives a pen pal; a malformed entry within is skipped. */
        private fun parsePenPal(json: JsonObject, lang: String): PenPal? {
            val studentId = json.str("studentId")?.trim()?.uppercase() ?: return null
            val name = localized(json, "name", lang).ifBlank { return null }
            return PenPal(
                studentId = studentId,
                name = name,
                nickname = localized(json, "nickname", lang).ifBlank { null },
                placement = json.str("placement"),
                pairedAt = parseLocal(json.str("pairedAt").orEmpty())?.toInstant(),
                pausedBy = json.str("pausedBy"),
                allowsMe = json.obj("allowsMe")?.let(::parseAllows),
                iAllow = json.obj("iAllow")?.let(::parseAllows),
                courses = json.list("courses") { o, _ -> parseCourse(o, lang) },
                clubs = json.list("clubs") { o, _ ->
                    o.long("id")?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.let { PenPalClub(it.toInt(), o.str("colorHex")) }
                }.orEmpty(),
                assignments = json.list("assignments") { o, _ -> parsePenPalAssignment(o, lang) }.orEmpty(),
                pairedByMe = if (json.has("pairedByMe")) json.bool("pairedByMe", false) else null,
            )
        }

        /** As the backend names the switches. */
        private fun parseAllows(json: JsonObject) = PenPalAllows(
            latestClassTable = json.bool("latest_class_table", false),
            pastClassTables = json.bool("past_class_tables", false),
            clubs = json.bool("clubs", false),
            assignments = json.bool("assignments", false),
        )

        /** A request without a student ID or a time is skipped. */
        private fun parsePenPalRequests(json: JsonObject, lang: String): PenPalRequestLists {
            fun student(o: JsonObject) = o.str("studentId")?.trim()?.uppercase()
                ?.let { PenPalStudent(it, localized(o, "name", lang).ifBlank { null }) }
            fun date(o: JsonObject) = parseLocal(o.str("date").orEmpty())?.toInstant()
            return PenPalRequestLists(
                received = json.list("received") { o, _ ->
                    val (from, at) = (student(o) ?: return@list null) to (date(o) ?: return@list null)
                    PenPalRequestLists.Received(DemoPenPals.requestId(from.studentId), from, at, o.bool("withdrawn", false))
                }.orEmpty(),
                sent = json.list("sent") { o, _ ->
                    PenPalRequestLists.Sent(student(o) ?: return@list null, date(o) ?: return@list null)
                }.orEmpty(),
            )
        }

        private fun parsePenPalAssignment(json: JsonObject, lang: String): PenPal.Assignment? = PenPal.Assignment(
            id = json.long("id") ?: return null,
            courseNo = json.str("courseNo") ?: return null,
            title = localized(json, "title", lang).ifBlank { return null },
            due = parseLocal(json.str("due").orEmpty())?.toInstant(),
            description = localized(json, "description", lang),
        )

        private fun parseAssignment(json: JsonObject, lang: String): Assignment? {
            val id = json.str("id") ?: return null
            val due = parseLocal(json.str("due").orEmpty()) ?: return null
            return Assignment(
                assignmentId = id,
                courseNo = json.str("courseNo").orEmpty(),
                courseName = localized(json, "courseName", lang),
                title = localized(json, "title", lang),
                dueDate = due,
                isCompleted = json.bool("completed", false),
            )
        }

        /**
         * The list shape; [DemoFeatures.bulletinDetail] makes its page of it, whose
         * fetch the demo account refuses like every other. [index] backs the
         * id when the entry has none, so hand-written entries do not have to
         * carry unique numbers to avoid colliding in the cache.
         */
        private fun parseBulletin(json: JsonObject, index: Int): BulletinSummary {
            val id = json.int("id", index + 1)
            val title = json.str("title").orEmpty()
            return BulletinSummary(
                id = id,
                externalId = json.str("externalId") ?: "demo-$id",
                title = title,
                titleClean = title.ifBlank { null },
                canonicalOrg = json.str("org"),
                contentTags = json.arr("tags")?.mapNotNull { it.primitiveString() }.orEmpty(),
                importance = json.str("importance"),
                summary = json.str("summary"),
                sourceUrl = json.str("sourceUrl"),
                postedAt = json.str("postedAt"),
            )
        }

        private fun parseCalendarEvent(json: JsonObject, index: Int): CalendarEvent? {
            val date = parseLocal(json.str("date").orEmpty()) ?: return null
            return CalendarEvent(
                eventId = json.str("id") ?: "demo-cal-${index + 1}",
                title = json.str("title").orEmpty(),
                date = date,
                // Anything else renders as a generic school event, the right
                // fallback for a typo in a hand-written file.
                sourceRaw = json.str("source") ?: "school",
            )
        }

        /**
         * `2026-09-15T23:59` (a space works too) or a plain date, in Taipei time; an ISO 8601 time
         * with a zone or an offset is that instant, as the iPhone reads the same file (DemoTime.date).
         */
        private fun parseLocal(raw: String): Date? {
            val normalized = raw.trim().replace(' ', 'T')
            if (normalized.isEmpty()) return null
            try {
                // A compact offset (+0800) as well as +08:00.
                val offset = normalized.replace(COMPACT_OFFSET, "$1:$2")
                return Date(OffsetDateTime.parse(offset).toInstant().toEpochMilli())
            } catch (_: DateTimeParseException) {
                // A time on Taipei's clock, below.
            }
            val local = try {
                LocalDateTime.parse(normalized)
            } catch (_: DateTimeParseException) {
                try {
                    LocalDate.parse(normalized).atStartOfDay()
                } catch (_: DateTimeParseException) {
                    return null
                }
            }
            return Date(local.atZone(ZONE).toInstant().toEpochMilli())
        }

        private fun com.google.gson.JsonElement.primitiveString(): String? =
            takeIf { it.isJsonPrimitive }?.asString

        private fun JsonObject.str(key: String): String? =
            get(key)?.primitiveString()?.takeIf { it.isNotBlank() }

        private fun JsonObject.bool(key: String, default: Boolean): Boolean =
            get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean ?: default

        private fun JsonObject.int(key: String, default: Int): Int =
            get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt ?: default

        /** A whole number alone: one with a fraction is none, rather than cut to another id. */
        private fun JsonObject.long(key: String): Long? =
            get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
                ?.let { runCatching { it.asBigDecimal.longValueExact() }.getOrNull() }

        private fun JsonObject.float(key: String, default: Float): Float =
            get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asFloat ?: default

        private fun JsonObject.obj(key: String): JsonObject? = get(key) as? JsonObject

        private fun JsonObject.arr(key: String): JsonArray? = get(key) as? JsonArray

        private fun <T> JsonObject.list(key: String, parse: (JsonObject, Int) -> T?): List<T>? =
            arr(key)?.mapIndexedNotNull { i, element -> (element as? JsonObject)?.let { parse(it, i) } }
    }
}
