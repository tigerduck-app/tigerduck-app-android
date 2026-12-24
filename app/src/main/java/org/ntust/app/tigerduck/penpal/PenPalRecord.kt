package org.ntust.app.tigerduck.penpal

import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * What makes a person in the class table list a pen pal (iOS `ImportedPerson.PenPal`,
 * PenPalRecord.swift): what the backend's list last said of the pairing, and what was last read
 * of the other student with the version each read named. `ImportedClassTableFile` keeps it.
 */
data class PenPalRecord(
    /** The school's name for the other student; null when the backend has none. */
    val name: String?,
    /** To the millisecond, as the file keeps it. */
    val pairedAt: Instant,
    /** The other student's switches: what this device may read. */
    val allowsMe: PenPalAllows,
    /** This student's own switches. */
    val iAllow: PenPalAllows,
    /** Whether either student's course sync pauses the pairing. */
    val paused: Boolean = false,
    val pausedBy: PausedBy? = null,
    /** The versions the list last named; null until a list names any. */
    val listed: PenPalVersions? = null,
    /** The versions of the class table and the clubs last read and applied. */
    val applied: Applied = Applied(),
    /** The other student's clubs as last read. */
    val clubs: List<PenPalClub> = emptyList(),
    /** `#RRGGBB` by semester, then course number. */
    val colors: Map<String, Map<String, String>> = emptyMap(),
    /** Whether the class table is a share code's, kept on this phone alone, until a read of the live one replaces it. */
    val tableFromCode: Boolean = false,
) {
    data class Applied(val classTable: String? = null, val clubs: String? = null)

    /**
     * Whether the backend would answer a read of [shared], as the list last said. Assignments
     * go with a frozen class table as with their own switch.
     */
    fun mayRead(shared: PenPalShared): Boolean {
        val listed = listed
        if (paused || listed == null || listed[shared] == PenPalVersions.REFUSED) return false
        return when (shared) {
            PenPalShared.CLASS_TABLE -> allowsMe.liveClassTable
            PenPalShared.CLUBS -> allowsMe.clubs
            PenPalShared.ASSIGNMENTS -> allowsMe.liveClassTable && allowsMe.assignments
        }
    }

    /** This record as [listed] describes the pairing now; the clubs go once they may no longer be read. */
    fun took(listed: ListedPenPal): PenPalRecord {
        val took = copy(
            name = listed.name,
            pairedAt = listed.pairedAt.truncatedTo(ChronoUnit.MILLIS),
            allowsMe = listed.allowsMe,
            iAllow = listed.iAllow,
            paused = listed.paused,
            pausedBy = listed.pausedBy,
            listed = listed.versions,
        )
        return if (took.mayRead(PenPalShared.CLUBS)) took else took.withoutClubs()
    }

    /** Without the clubs, and without the version they were read at, so the next read takes them again. */
    fun withoutClubs(): PenPalRecord = copy(clubs = emptyList(), applied = applied.copy(clubs = null))

    /** As last read, but at no version, so the next run reads the class table and the clubs again. */
    fun unread(): PenPalRecord = copy(applied = Applied())

    companion object {
        /** A new pen pal's record: what [listed] says, with nothing read yet. */
        fun of(listed: ListedPenPal): PenPalRecord =
            PenPalRecord(listed.name, listed.pairedAt, listed.allowsMe, listed.iAllow).took(listed)
    }
}

/** What the class table list marks a pen pal with (iOS `ClassTableListRows.Row.Mark`). */
sealed interface PenPalMark {
    /** Either student's course sync, or this device's own, pauses the pairing. */
    data object Paused : PenPalMark

    /** The live class table is off; the one shown is as last read, [since] then. */
    data class Frozen(val since: Instant) : PenPalMark
}
