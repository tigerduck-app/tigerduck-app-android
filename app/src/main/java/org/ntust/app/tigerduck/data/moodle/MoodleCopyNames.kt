package org.ntust.app.tigerduck.data.moodle

/** Where a course page's copies are kept in the account's Moodle cache. */
internal object MoodleCopyNames {
    fun materials(courseId: Int) = "courses/$courseId/materials"
    fun grades(courseId: Int) = "courses/$courseId/grades"
    fun members(courseId: Int) = "courses/$courseId/members"
    fun summary(courseId: Int) = "courses/$courseId/summary"
    fun forums(courseId: Int, term: String?) = term?.let { "terms/$it/forums" } ?: "courses/$courseId/forums"
}
