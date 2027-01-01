package org.ntust.app.tigerduck.ui.screen.penpals

import android.net.Uri

/** The pages the pen pals page opens, and a pen pal's own, which the class table list opens too. */
object PenPalRoutes {
    const val ARG_ID = "id"
    const val ARG_SEMESTER = "semester"
    const val ARG_COURSE_NO = "courseNo"
    const val ARG_ASSIGNMENT_ID = "assignmentId"
    const val ARG_STUDENT_ID = "studentId"
    const val ARG_NAME = "name"

    const val REQUESTS = "penPalRequests"
    const val BLOCKED = "penPalBlocked"
    const val PAGE = "penPal/{$ARG_ID}"
    const val ASSIGNMENT = "penPal/{$ARG_ID}/assignment/{$ARG_SEMESTER}/{$ARG_COURSE_NO}/{$ARG_ASSIGNMENT_ID}"
    const val REPORT = "penPalReport/{$ARG_STUDENT_ID}?$ARG_NAME={$ARG_NAME}"

    /** [id] is a pairing's. */
    fun page(id: String) = "penPal/$id"

    fun assignment(id: String, semester: String, courseNo: String, assignmentId: Long) =
        "penPal/$id/assignment/$semester/$courseNo/$assignmentId"

    fun report(studentId: String, name: String?) =
        "penPalReport/${Uri.encode(studentId)}" + name?.let { "?$ARG_NAME=${Uri.encode(it)}" }.orEmpty()
}
