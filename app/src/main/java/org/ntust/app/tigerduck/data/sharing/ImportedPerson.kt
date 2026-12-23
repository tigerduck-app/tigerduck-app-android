package org.ntust.app.tigerduck.data.sharing

import org.ntust.app.tigerduck.clubs.ClubColors
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.model.ImportedPersonDto
import org.ntust.app.tigerduck.data.model.ImportedTermDto
import org.ntust.app.tigerduck.penpal.PenPalMark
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
        /** The courses withdrawn from in the second round, which a pen pal's class table draws grey; none is in [courseNos]. */
        val withdrawnNos: List<String> = emptyList(),
        val withdrawnCourses: List<Course> = emptyList(),
    ) {
        /** Every course to look up, and every one looked up. */
        val allNos: List<String> get() = courseNos + withdrawnNos
        val allCourses: List<Course> get() = courses + withdrawnCourses

        /** This term with [found] as the courses looked up, of [allNos]. */
        fun with(found: List<Course>): Term {
            val (withdrawn, taken) = found.partition { it.courseNo in withdrawnNos }
            return copy(courses = taken, withdrawnCourses = withdrawn)
        }
    }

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

    /** The term to open this class table on: [keeping] when the person shared it, else their latest. */
    fun semester(keeping: String): String =
        if (keeping in semesters) keeping else semesters.firstOrNull() ?: keeping

    fun courses(semester: String): List<Course> = terms.firstOrNull { it.semester == semester }?.courses.orEmpty()

    fun withdrawnCourses(semester: String): List<Course> = terms.firstOrNull { it.semester == semester }?.withdrawnCourses.orEmpty()

    /** Whether [semester]'s term lists a course whose details it lacks, which a lookup may fill (iOS PenPalRecord.swift:86-89). */
    fun lacksDetails(semester: String): Boolean {
        val term = terms.firstOrNull { it.semester == semester } ?: return false
        return !term.allCourses.mapTo(HashSet()) { it.courseNo }.containsAll(term.allNos)
    }

    /** The name shown where the nickname is blank: the school's name for a pen pal, else the student ID. */
    val defaultNickname: String get() = PenPalStudent.defaultNickname(penPal?.name, studentId)

    /**
     * A pen pal's mark in the class table list: paused while either student's course sync, or
     * [ownSyncOff], pauses the pairing; else frozen since the last read while the live class
     * table is off. One never read has nothing to be out of date (iOS ClassTableListMark.swift).
     */
    fun listMark(ownSyncOff: Boolean): PenPalMark? {
        val penPal = penPal ?: return null
        if (penPal.paused || ownSyncOff) return PenPalMark.Paused
        return if (penPal.allowsMe.liveClassTable || terms.isEmpty()) null else PenPalMark.Frozen(importedAt)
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
    terms = terms.map { ImportedTermDto(it.semester, it.courseNos, it.courses, it.withdrawnNos.ifEmpty { null }, it.withdrawnCourses.ifEmpty { null }) },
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
    return ImportedPerson.Term(
        semester, courseNos, DataCache.usableRows(courses),
        withdrawnNos.orEmpty().filterNotNull(), DataCache.usableRows(withdrawnCourses.orEmpty().filterNotNull()),
    )
}
