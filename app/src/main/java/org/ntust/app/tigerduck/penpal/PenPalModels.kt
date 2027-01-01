// The backend's pen pal routes as values (`docs/api-v4.md` on tigerduck-backend, "Pen pals"), as
// iOS's PenPalAPI.swift reads them. PenPalWire turns JSON into these; nothing here is read by
// reflection, so R8 may rename all of it.

package org.ntust.app.tigerduck.penpal

import java.io.IOException
import java.time.Instant

/** What is read of a pen pal. */
enum class PenPalShared { CLASS_TABLE, CLUBS, ASSIGNMENTS }

/** What one student lets a pen pal see, each behind its own switch, in the order their page shows them. */
enum class PenPalSwitch { LATEST_CLASS_TABLE, PAST_CLASS_TABLES, CLUBS, ASSIGNMENTS }

/** A side's four switches: `allows_me` (the other student's) or `i_allow` (the caller's own). */
data class PenPalAllows(
    /** The class table of the current term and later ones. */
    val latestClassTable: Boolean,
    val pastClassTables: Boolean,
    val clubs: Boolean,
    val assignments: Boolean,
) {
    val sharesClassTables: Boolean get() = latestClassTable || pastClassTables

    operator fun get(switch: PenPalSwitch): Boolean = when (switch) {
        PenPalSwitch.LATEST_CLASS_TABLE -> latestClassTable
        PenPalSwitch.PAST_CLASS_TABLES -> pastClassTables
        PenPalSwitch.CLUBS -> clubs
        PenPalSwitch.ASSIGNMENTS -> assignments
    }

    fun with(switch: PenPalSwitch, value: Boolean): PenPalAllows = when (switch) {
        PenPalSwitch.LATEST_CLASS_TABLE -> copy(latestClassTable = value)
        PenPalSwitch.PAST_CLASS_TABLES -> copy(pastClassTables = value)
        PenPalSwitch.CLUBS -> copy(clubs = value)
        PenPalSwitch.ASSIGNMENTS -> copy(assignments = value)
    }

    /** Whether a term [before] shared is no longer. */
    fun sharesFewerTerms(before: PenPalAllows): Boolean =
        (before.latestClassTable && !latestClassTable) || (before.pastClassTables && !pastClassTables)
}

/** The caller's own switches a `PATCH` sets; one left null stays as it is, and is not sent. */
data class PenPalAllowChange(
    val latestClassTable: Boolean? = null,
    val pastClassTables: Boolean? = null,
    val clubs: Boolean? = null,
    val assignments: Boolean? = null,
) {
    companion object {
        /** A change of [switch] alone. */
        fun of(switch: PenPalSwitch, value: Boolean): PenPalAllowChange = when (switch) {
            PenPalSwitch.LATEST_CLASS_TABLE -> PenPalAllowChange(latestClassTable = value)
            PenPalSwitch.PAST_CLASS_TABLES -> PenPalAllowChange(pastClassTables = value)
            PenPalSwitch.CLUBS -> PenPalAllowChange(clubs = value)
            PenPalSwitch.ASSIGNMENTS -> PenPalAllowChange(assignments = value)
        }
    }
}

/**
 * A student as a pairing code or a request names them: the student ID, the school's name when it
 * has one, and their Moodle user, whose picture is public, when the backend knows it.
 */
data class PenPalStudent(val studentId: String, val name: String?, val moodleUserId: Int? = null) {
    /** "name studentId", or the student ID alone without a name. */
    val label: String get() = listOfNotNull(name?.takeIf { it.isNotEmpty() }, studentId).joinToString(" ")

    companion object {
        /** The school's name alone, else the student ID: the class table's header holds the name beside the term. */
        fun defaultNickname(name: String?, studentId: String?): String =
            name?.takeIf { it.isNotEmpty() } ?: studentId.orEmpty()
    }
}

/** Whose course sync pauses a pairing. */
enum class PausedBy(val wire: String) {
    ME("me"),
    THEM("them"),
    BOTH("both"),
    ;

    companion object {
        /** Null for none, and for a value this build does not know. */
        fun of(wire: String?): PausedBy? = entries.firstOrNull { it.wire == wire }
    }
}

/** The version each read would answer with now, or [REFUSED] for one the backend would refuse. */
data class PenPalVersions(val classTable: String, val clubs: String, val assignments: String) {
    operator fun get(shared: PenPalShared): String = when (shared) {
        PenPalShared.CLASS_TABLE -> classTable
        PenPalShared.CLUBS -> clubs
        PenPalShared.ASSIGNMENTS -> assignments
    }

    companion object {
        const val REFUSED = "0"
    }
}

/**
 * A pen pal as the backend answers one. [id] is the pairing's, the same for both students, in
 * lower case. A pairing's own answers (an accept, a `PATCH`) carry no pause or versions: they
 * read as not paused, with [versions] null; the list carries them.
 */
data class ListedPenPal(
    val id: String,
    val studentId: String,
    val name: String?,
    val pairedAt: Instant,
    val allowsMe: PenPalAllows,
    val iAllow: PenPalAllows,
    val paused: Boolean,
    val pausedBy: PausedBy?,
    val versions: PenPalVersions?,
    val moodleUserId: Int? = null,
    /** Whether the pairing is no news to the caller, whose own step made it; null from a backend that does not say. */
    val pairedByMe: Boolean? = null,
)

/**
 * `GET pen-pals`, oldest pairing first. [lastSharingDevice] is whether this device alone has
 * TigerSync and course sync both on, as the backend holds them; null when the backend does not say.
 * [receivedRequests] are the ids of the requests that wait for the caller's answer.
 */
data class PenPalList(
    val penPals: List<ListedPenPal>,
    val lastSharingDevice: Boolean?,
    val version: String,
    val receivedRequests: List<String> = emptyList(),
)

/** A pen pal's class table: course numbers by term, each with the owner's color, `#RRGGBB` or null. */
data class PenPalClassTable(val terms: List<Term>, val version: String) {
    data class Term(val semester: String, val courses: List<Course>)

    data class Course(val courseNo: String, val color: String?)
}

/** A club a pen pal subscribes to, by its directory id, with the owner's color, `#RRGGBB` or null. */
data class PenPalClub(val id: Int, val color: String?)

data class PenPalClubs(val clubs: List<PenPalClub>, val version: String)

/** A pen pal's assignment. [id] is Moodle's; the two times are the assignment's own, without the owner's extension. */
data class PenPalAssignment(
    val id: Long,
    val semester: String,
    val courseNo: String,
    val title: String,
    val dueAt: Instant?,
    val cutoffAt: Instant?,
    val description: String,
    val done: Boolean,
)

data class PenPalAssignments(val assignments: List<PenPalAssignment>, val version: String)

/**
 * A pairing code as the student who asks with it reads it. [student] is the other
 * side while there is one to show, and [penPal] the pairing once made, null again after that
 * pairing ended. A [persistent] one is a student's link rather than a one-time code: asking with it
 * leaves a request behind, and nobody waits at the other end.
 */
data class PenPalCodeState(
    val status: Status,
    val expiresAt: Instant?,
    val student: PenPalStudent?,
    val penPal: ListedPenPal?,
    val persistent: Boolean = false,
) {
    enum class Status(val wire: String) {
        WAITING("waiting"),
        ASKED("asked"),
        PAIRED("paired"),
        GONE("gone"),
        REFUSED("refused"),
        ;

        companion object {
            fun of(wire: String): Status? = entries.firstOrNull { it.wire == wire }
        }
    }
}

/** The backend's refusals a pen pal screen tells apart, by their `error` code. */
enum class PenPalRefusal(val code: String) {
    CODE_NOT_FOUND("code_not_found"),
    PEN_PAL_NOT_FOUND("pen_pal_not_found"),
    SYNC_OFF("sync_off"),
    PEN_PAL_LIMIT("pen_pal_limit"),
    PEN_PAL_UNAVAILABLE("pen_pal_unavailable"),
    ALREADY_PEN_PALS("already_pen_pals"),
    OWN_CODE("own_code"),
    REQUEST_GONE("request_gone"),
    PAUSED("paused"),
    CLASS_TABLE_FROZEN("class_table_frozen"),
    NOT_ALLOWED("not_allowed"),
    TOO_MANY_CODES("too_many_pen_pal_codes"),
    SUSPENDED("suspended"),
    BLOCKED_BY_ME("blocked_by_me"),
    REQUEST_LIMIT("request_limit"),
    REQUEST_NOT_FOUND("request_not_found"),
    REQUEST_UNAVAILABLE("request_unavailable"),
    TOO_MANY_REQUESTS("too_many_pen_pal_requests"),
    STUDENT_NOT_FOUND("student_not_found"),
    TOO_MANY_REPORTS("too_many_pen_pal_reports"),
    ;

    companion object {
        fun of(code: String?): PenPalRefusal? = entries.firstOrNull { it.code == code }
    }
}

/** The backend refused a pen pal request with a code a screen tells apart; [status] is the HTTP status. */
class PenPalRefusedException(val refusal: PenPalRefusal, val status: Int) : IOException("pen pal refusal ${refusal.code}")

/** An answer that is not the shape the contract gives it. Its message names a field, never a value. */
class PenPalUnreadableException(message: String) : IOException(message)

/**
 * A value with the ETag it came with, which a later read sends back as `If-None-Match`. A store
 * that keeps the decoded value rather than the answer's body keeps the build that decoded it too,
 * and drops the ETag under another ([org.ntust.app.tigerduck.data.sharing.ImportedClassTableFile]):
 * a later build may read more of the same answer.
 */
data class ETagged<T>(val value: T, val etag: String?)
