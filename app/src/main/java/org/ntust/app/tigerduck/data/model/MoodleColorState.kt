package org.ntust.app.tigerduck.data.model

/**
 * What the app remembers about which courses take Moodle's default color, kept in
 * `moodle_course_colors.json` (see `MoodleColorBook`).
 *
 * Every field is nullable: Gson builds this class without its constructor (see CLAUDE.md), so a
 * field added later reads back from an older file as null rather than crashing.
 */
data class MoodleColorState(
    /**
     * Every course that has been given its automatic color, so only a course new to the app is ever
     * moved. A course is its Moodle idnumber, which carries its term, or its number while it has none.
     */
    val known: List<String>? = null,
    /** Courses colored while their Moodle id was unknown, which move to Moodle's color when it arrives. */
    val awaiting: List<String>? = null,
    /**
     * Courses that take one of Moodle's colors, with it as `#RRGGBB`: the one Moodle draws them in,
     * or while they wait, the one their number gives. A course waiting since before that has none.
     */
    val moodle: Map<String, String>? = null,
    /**
     * The newest term known when this was added to an install that already had courses: a course
     * of this term or an earlier one with no record is existing, however late it is fetched again.
     * Only a later term's courses are new.
     */
    val upgradeTerm: String? = null,
    /**
     * The last automatic colors the backend gave each course, this phone's own or another device's,
     * as `#RRGGBB`, the latest last: a course holding one as its `customColorHex` has no pick of the
     * student's.
     */
    val filled: Map<String, List<String>>? = null,
    /** Courses moved to their Moodle color that the backend has not been seen holding yet. */
    val unsent: List<String>? = null,
    /** A hash of the student this belongs to, so a file a sign-out cut short is not the next student's. */
    val owner: String? = null,
)
