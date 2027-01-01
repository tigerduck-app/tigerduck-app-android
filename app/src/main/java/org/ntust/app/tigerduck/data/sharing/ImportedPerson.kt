package org.ntust.app.tigerduck.data.sharing

import org.ntust.app.tigerduck.clubs.ClubColors
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.model.ImportedPersonDto
import org.ntust.app.tigerduck.data.model.ImportedTermDto
import org.ntust.app.tigerduck.penpal.PenPalAllows
import org.ntust.app.tigerduck.penpal.PenPalRecord
import org.ntust.app.tigerduck.penpal.PenPalStudent
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.time.AcademicTerm
import java.time.Instant

/**
 * Someone in the class table list: a class table the user imported from a share code, or a pen
 * pal, whose class table the backend serves while both students allow it.
 */
data class ImportedPerson(
    val id: String,
    /** Null when the share code carried none. */
    val studentId: String?,
    val nickname: String,
    val importedAt: Instant,
    val sharedAt: Instant?,
    val terms: List<Term>,
    /** Where the class table switcher lists them; a new import goes in the rotation. */
    val placement: Placement = Placement.ROTATION,
    /** Set for a pen pal, whose [id] is the pairing's; an imported class table has none. */
    val penPal: PenPalRecord? = null,
) {
    data class Term(
        /** The app's semester code, such as `1151`. */
        val semester: String,
        val courseNos: List<String>,
        /** The courses' names, times and rooms from NTUST's course query. */
        val courses: List<Course>,
        /**
         * The language [courses] were looked up in, as the course query names it (`zh`, `en`). Null
         * when not known: one kept by an older build, or an import, which follows no language.
         */
        val language: String? = null,
    )

    /**
     * Where the class table switcher lists someone: in the double tap's rotation, which the menus
     * list under the user, in the long-press menu on their own, or in the menus' Other submenu.
     * [stored] is the file's spelling, iOS `ImportedPerson.Placement`'s raw value.
     */
    enum class Placement(val stored: String) {
        ROTATION("rotation"),
        LONG_PRESS_MENU("longPressMenu"),
        OTHER("other");

        companion object {
            /** A file from before placements has none, and a later build's this one does not know reads as the rotation too. */
            fun stored(value: String?): Placement = entries.firstOrNull { it.stored == value } ?: ROTATION
        }
    }

    /** Newest first, as the term picker lists them. */
    val semesters: List<String> get() = terms.map { it.semester }.sortedWith(AcademicTerm.newestFirst)

    /** The term to open this class table on: the [nearest] term's when the person shared it, else the closest to it they did. */
    fun semester(nearest: String): String = AcademicTerm.nearest(nearest, semesters) ?: nearest

    fun courses(semester: String): List<Course> = terms.firstOrNull { it.semester == semester }?.courses.orEmpty()

    /** Whether [semester]'s term lists a course whose details it lacks, which a lookup may fill (iOS PenPalRecord.swift:86-89). */
    fun lacksDetails(semester: String): Boolean {
        val term = terms.firstOrNull { it.semester == semester } ?: return false
        return !term.courses.mapTo(HashSet()) { it.courseNo }.containsAll(term.courseNos)
    }

    /** The name shown where the nickname is blank: the school's name for a pen pal, else the student ID. */
    val defaultNickname: String get() = PenPalStudent.defaultNickname(penPal?.name, studentId)

    /** Whether either student's course sync, or this device's own ([ownSyncOff]), pauses the pairing with this pen pal. */
    fun isPaused(ownSyncOff: Boolean): Boolean = penPal != null && (penPal.paused || ownSyncOff)

    /**
     * Without the class tables the pen pal shared [before] and no longer does, those of
     * [currentTerm] and later by one switch and earlier ones by the other (iOS PenPalRecord.swift).
     * The version read no longer fits what is left, so the rest is read again. One imported from a
     * share code stays.
     */
    fun withoutUnsharedClassTables(before: PenPalAllows?, currentTerm: String): ImportedPerson {
        val record = penPal?.takeUnless { it.tableFromCode } ?: return this
        val unread = record.applied.copy(classTable = null)
        val allows = record.allowsMe
        if (!allows.sharesClassTables) {
            return if (terms.isEmpty() && record.colors.isEmpty()) this
            else copy(terms = emptyList(), penPal = record.copy(colors = emptyMap(), applied = unread))
        }
        if (before == null || !allows.sharesFewerTerms(before)) return this
        val ended = semesters.filter { semester ->
            if (AcademicTerm.newestFirst.compare(semester, currentTerm) > 0) before.pastClassTables && !allows.pastClassTables
            else before.latestClassTable && !allows.latestClassTable
        }.toSet()
        if (ended.isEmpty()) return this
        return copy(terms = terms.filterNot { it.semester in ended }, penPal = record.copy(colors = record.colors - ended, applied = unread))
    }

    /** A pen pal's own course colors in [semester] as `0xRRGGBB`, by course number; empty for anyone else. */
    fun ownerColors(semester: String): Map<String, Int> = buildMap {
        penPal?.colors?.get(semester)?.forEach { (courseNo, hex) -> ClubColors.parse(hex)?.let { put(courseNo, it) } }
    }
}

internal fun ImportedPerson.toDto() = ImportedPersonDto(
    id = id,
    studentId = studentId,
    nickname = nickname,
    importedAtMillis = importedAt.toEpochMilli(),
    sharedAtMillis = sharedAt?.toEpochMilli(),
    terms = terms.map { ImportedTermDto(it.semester, it.courseNos, it.courses, it.language) },
    placement = placement.stored,
    penPal = penPal?.let(ImportedClassTableFile::penPalJson),
)

/**
 * Null when a key the store always writes is missing, or a pen pal's record does not read; a
 * missing placement is the rotation, and a missing record an imported class table.
 */
internal fun ImportedPersonDto.toPerson(): ImportedPerson? {
    val id = id ?: return null
    val nickname = nickname ?: return null
    val terms = terms?.map { it?.toTerm() ?: return null } ?: return null
    val penPal = penPal?.takeUnless { it.isJsonNull }?.let { ImportedClassTableFile.penPal(it) ?: return null }
    return ImportedPerson(
        id = id,
        studentId = studentId,
        nickname = nickname,
        importedAt = Instant.ofEpochMilli(importedAtMillis),
        sharedAt = sharedAtMillis?.let(Instant::ofEpochMilli),
        terms = terms,
        placement = ImportedPerson.Placement.stored(placement),
        penPal = penPal,
    )
}

private fun ImportedTermDto.toTerm(): ImportedPerson.Term? {
    val semester = semester ?: return null
    val courseNos = courseNos?.map { it ?: return null } ?: return null
    val courses = courses?.filterNotNull() ?: return null
    return ImportedPerson.Term(semester, courseNos, DataCache.usableRows(courses), language)
}
