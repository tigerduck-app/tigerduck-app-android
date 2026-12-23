package org.ntust.app.tigerduck.demo

import org.ntust.app.tigerduck.network.model.moodle.MoodleAssignmentSubmission
import org.ntust.app.tigerduck.network.model.moodle.MoodleCourseMaterials
import org.ntust.app.tigerduck.network.model.moodle.MoodleDiscussion
import org.ntust.app.tigerduck.network.model.moodle.MoodleFile
import org.ntust.app.tigerduck.network.model.moodle.MoodleGradeItem
import org.ntust.app.tigerduck.network.model.moodle.MoodleMember
import org.ntust.app.tigerduck.network.model.moodle.MoodlePost

/**
 * The demo student's courses on Moodle, from `assets/demo.json`'s `moodle` section: a few
 * announcements, grades, members and a summary per course, and for one a forum with threads and
 * materials, so the course detail's Moodle screens have something to show without a network. Read in the app's own models, so the screens take
 * exactly the path they take for a real account.
 */
data class DemoMoodle(
    /** The demo student's own Moodle user, which the members list counts as "you". */
    val ownMemberId: Int,
    val courses: List<DemoMoodleCourse>,
    /** The bytes of each file the fixture gives content to, by the file's demo URL. */
    val content: Map<String, ByteArray> = emptyMap(),
)

data class DemoMoodleCourse(
    val courseNo: String,
    val moodleId: Int,
    val fullname: String,
    val summaryHtml: String,
    val announcements: List<MoodleDiscussion>,
    val grades: List<MoodleGradeItem>,
    val members: List<MoodleMember>,
    val assignments: List<DemoMoodleAssignment>,
    /** The course's general forums, with every post of their discussions. */
    val forums: List<DemoMoodleForum> = emptyList(),
    val materials: MoodleCourseMaterials = MoodleCourseMaterials(emptyList()),
) {
    val newsForumId: Int get() = moodleId * 10 + 1
}

/**
 * What the demo student's assignment page shows beyond Home's row, which the file's top-level
 * `assignments` entry of the same [id] gives: the description and attachments, and the
 * submission as Moodle would answer it, with its comments and its group's name.
 */
data class DemoMoodleAssignment(
    val id: Int,
    val cmid: Int,
    /** HTML. */
    val intro: String,
    val attachments: List<MoodleFile>,
    val teamSubmission: Boolean,
    val noSubmissions: Boolean,
    /** Null for one with no record on Moodle yet. */
    val submission: MoodleAssignmentSubmission?,
)

/** A general forum of a demo course: its discussions as a list gives them, and each one's posts. */
data class DemoMoodleForum(
    val id: Int,
    val cmid: Int,
    val name: String,
    val intro: String?,
    val discussions: List<MoodleDiscussion>,
    val posts: Map<Int, List<MoodlePost>>,
)
