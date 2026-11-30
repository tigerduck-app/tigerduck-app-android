package org.ntust.app.tigerduck.shared.timeline

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.Locale

/**
 * One row of the school's course-changes feed: a class cancelled, moved to another room or online,
 * started or ended at another time, assessed, or given a note, on the class days the server
 * resolved for it. Ported from iOS `CourseChange`.
 */
data class CourseChange(
    /** Unique across terms. */
    val id: Int,
    val courseNo: String,
    val kind: Kind,
    /** NTUST period codes the change covers; null covers every period the course meets that day. */
    val periods: List<String>?,
    val room: String?,
    /** The new time as `HH:mm`, Taipei time. */
    val start: String?,
    val end: String?,
    /**
     * A note's text, an assessment's name (required), or an online or cancelled class's description
     * (optional; 錄影授課 for a lecture replaced by a recording, from backend 4.7.1).
     */
    val noteZh: String?,
    /** `note_en`, or [noteZh] when the feed has none. */
    val noteEn: String?,
) {
    enum class Kind(val wire: String) {
        CANCELLED("cancelled"),
        ROOM("room"),
        START("start"),
        END("end"),
        NOTE("note"),

        /** Every student is assessed in the class, which the app asks the feed for by `kinds` (ADR 0031). */
        ASSESSMENT("assessment"),

        /** The class is held online instead of in its room; asked for by `kinds` too. */
        ONLINE("online");

        companion object {
            fun of(wire: String): Kind? = entries.firstOrNull { it.wire == wire }
        }
    }

    fun covers(period: String): Boolean = periods?.contains(period) ?: true

    /** The note in the app's language: Chinese in either script, English otherwise. */
    fun note(locale: Locale): String? = if (locale.language == "zh") noteZh else noteEn

    companion object {
        /**
         * The note the school gave a cancellation among [changes], newest first: the first one's
         * that has one in [locale]'s language, as [note] picks it, trimmed. Null when none has, so
         * the cancellation reads as it did before the feed carried one.
         */
        fun cancelledNote(changes: List<CourseChange>, locale: Locale): String? =
            changes.firstNotNullOfOrNull { change ->
                change.takeIf { it.kind == Kind.CANCELLED }?.note(locale)?.trim()?.takeIf { it.isNotEmpty() }
            }

        /**
         * A cancellation as the app writes it: [cancelled] (停課), then the school's [note] for it
         * when it gave one, as the 課程異動 list joins a value and its detail: `停課 · 錄影授課`.
         */
        fun cancelledText(cancelled: String, note: String?): String = if (note == null) cancelled else "$cancelled · $note"
    }
}

/**
 * The current term's course changes from `calendar/course-changes`, by course and class day.
 * [term] only tells whether the feed has answered; rows match by course number and day alone.
 * Ported from iOS `CourseChanges`.
 */
class CourseChanges private constructor(
    val term: String,
    private val byCourseDay: Map<Key, List<CourseChange>>,
) {
    private data class Key(val courseNo: String, val day: LocalDate)

    fun changes(courseNo: String, day: LocalDate): List<CourseChange> = byCourseDay[Key(courseNo, day)].orEmpty()

    /** The days [courseNo] has a change on, earliest first. */
    fun days(courseNo: String): List<LocalDate> = byCourseDay.keys.filter { it.courseNo == courseNo }.map { it.day }.sorted()

    fun isCancelled(courseNo: String, day: LocalDate, period: String): Boolean =
        changes(courseNo, day).any { it.kind == CourseChange.Kind.CANCELLED && it.covers(period) }

    override fun equals(other: Any?): Boolean =
        other is CourseChanges && term == other.term && byCourseDay == other.byCourseDay

    override fun hashCode(): Int = 31 * term.hashCode() + byCourseDay.hashCode()

    override fun toString(): String = "CourseChanges(term=$term, ${byCourseDay.values.sumOf { it.size }} entries)"

    companion object {
        /** No feed yet: every screen looks as it did before course changes. */
        val EMPTY = CourseChanges("", emptyMap())

        /**
         * Changes made in memory rather than read from the feed, one row on each of its days: the
         * watch rebuilds the phone's changes from the classes the phone sent it. [term] is empty
         * as no feed has answered.
         */
        fun of(rows: List<Pair<LocalDate, CourseChange>>): CourseChanges {
            val index = LinkedHashMap<Key, MutableList<CourseChange>>()
            for ((day, change) in rows) index.getOrPut(Key(change.courseNo, day)) { mutableListOf() } += change
            return CourseChanges("", index)
        }

        /**
         * The feed's 200 body. Read by hand rather than by Gson, so a row of an unexpected shape is
         * dropped and the rest still shows; a body that is not an object with a term and a changes
         * array throws, and the caller keeps the copy it has.
         */
        fun decode(json: String): CourseChanges {
            val value = JSONTokener(json).nextValue()
            if (value !is JSONObject) throw JSONException("not a course changes feed")
            val term = value.opt("term") as? String ?: throw JSONException("course changes feed without a term")
            val rows = value.opt("changes") as? JSONArray ?: throw JSONException("course changes feed without changes")
            val read = ArrayList<ReadRow>()
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                val change = change(row) ?: continue
                val days = stringList(row, "class_days") ?: continue
                read += ReadRow(change, firstDay(row), days.mapNotNull(::day))
            }
            // Newest first, so every reader that takes the first row of a kind gets the one that
            // wins. The backend reads rows by first day, then id, and its last row of a kind wins
            // (`meeting_changes`); here that is the latest first day, then the highest id. Rows
            // without a first day come last, and the sort is stable for rows that tie fully.
            read.sortWith(compareByDescending<ReadRow> { it.firstDay ?: LocalDate.MIN }.thenByDescending { it.change.id })
            val index = LinkedHashMap<Key, MutableList<CourseChange>>()
            for (row in read) {
                for (day in row.days) index.getOrPut(Key(row.change.courseNo, day)) { mutableListOf() } += row.change
            }
            return CourseChanges(term, index)
        }

        private class ReadRow(val change: CourseChange, val firstDay: LocalDate?, val days: List<LocalDate>)

        /** The day a row starts on: `day` for a one-day row, `from` for a range; null when it has neither. */
        private fun firstDay(row: JSONObject): LocalDate? =
            ((row.opt("from") as? String) ?: (row.opt("day") as? String))?.let(::day)

        /** Null for a row of the wrong shape, a kind this build does not know, or a row missing its kind's value. */
        private fun change(row: JSONObject): CourseChange? {
            val id = when (val raw: Any? = row.opt("id")) {
                is Int -> raw
                is Long -> raw.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()
                else -> null
            } ?: return null
            val courseNo = row.opt("course_no") as? String ?: return null
            val kind = (row.opt("kind") as? String)?.let(CourseChange.Kind::of) ?: return null
            val periods = if (row.isNull("periods")) null else stringList(row, "periods") ?: return null
            val strings = listOf("room", "start", "end", "note_zh", "note_en").associateWith { key ->
                if (row.isNull(key)) null else row.opt(key) as? String ?: return null
            }
            // An online class's description is optional; an assessment's name is not.
            val value = when (kind) {
                CourseChange.Kind.CANCELLED, CourseChange.Kind.ONLINE -> null
                CourseChange.Kind.ROOM -> strings["room"]
                CourseChange.Kind.START -> strings["start"]
                CourseChange.Kind.END -> strings["end"]
                CourseChange.Kind.NOTE, CourseChange.Kind.ASSESSMENT -> strings["note_zh"]
            }
            if (kind != CourseChange.Kind.CANCELLED && kind != CourseChange.Kind.ONLINE && value.isNullOrEmpty()) return null
            return CourseChange(
                id = id,
                courseNo = courseNo,
                kind = kind,
                periods = periods,
                room = strings["room"],
                start = strings["start"],
                end = strings["end"],
                noteZh = strings["note_zh"],
                noteEn = strings["note_en"] ?: strings["note_zh"],
            )
        }

        /** An absent or null key reads as an empty list; anything but an array of strings as null. */
        private fun stringList(row: JSONObject, key: String): List<String>? {
            if (row.isNull(key)) return emptyList()
            val array = row.opt(key) as? JSONArray ?: return null
            return (0 until array.length()).map { array.opt(it) as? String ?: return null }
        }

        private fun day(text: String): LocalDate? =
            try {
                LocalDate.parse(text)
            } catch (_: DateTimeParseException) {
                null
            }
    }
}
