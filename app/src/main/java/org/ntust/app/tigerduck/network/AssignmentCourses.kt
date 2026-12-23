// Which of the student's Moodle courses an assignments fetch asks about.

package org.ntust.app.tigerduck.network

import org.ntust.app.tigerduck.data.WithdrawnCourses
import org.ntust.app.tigerduck.network.model.MoodleEnrolledCourse
import org.ntust.app.tigerduck.shared.Course

/**
 * The courses asked about ([asked]), and whether a dropped course is why there are none
 * ([onlyDropped]): the term then has no assignments, where a term Moodle has no course for yet
 * says nothing of the ones held.
 */
internal data class AssignmentCourses(val asked: List<MoodleEnrolledCourse>, val onlyDropped: Boolean) {
    companion object {
        /**
         * The courses of [enrolled] behind [roster], or behind [cached], the term's courses, without
         * one; with neither naming a course, every course of [semester]. Matched on every code a
         * course answers to (`MoodleCourseIds.forRoster`): the roster holds the student's own
         * department's code, which for a co-listed course is not always the one in its idnumber.
         *
         * Never a course of [dropped], the term's drop list, which Moodle keeps the student in,
         * unless [roster] names it or it was added back by hand.
         */
        fun of(
            enrolled: List<MoodleEnrolledCourse>,
            semester: String,
            roster: Set<String>?,
            cached: List<Course>,
            dropped: Set<String>,
        ): AssignmentCourses {
            val gone = dropped - WithdrawnCourses.byHand(cached) - roster.orEmpty()
            val named = roster ?: cached.mapTo(mutableSetOf()) { it.courseNo }
            val chosen = if (named.isEmpty()) enrolled.filter { it.semesterCode == semester } else MoodleCourseIds.forRoster(enrolled, named)
            val asked = chosen.filter { course ->
                val codes = course.courseNos
                codes.none { it in gone } || codes.any { it in named && it !in gone }
            }
            return AssignmentCourses(asked, onlyDropped = asked.isEmpty() && chosen.isNotEmpty())
        }
    }
}
