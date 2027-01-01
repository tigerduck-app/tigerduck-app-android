package org.ntust.app.tigerduck.inbox

/** One line of the notifications page, as the iPhone's `InboxItem`. */
data class InboxItem(
    val content: InboxContent,
    /** The thing's own name; for news of a pen pal, the other student's, which the page puts in a sentence. */
    val title: String,
    val course: InboxCourse? = null,
    /** What follows the kind and the course: a final grade, or the other student's ID. */
    val detail: String? = null,
    val atMs: Long,
    val isRead: Boolean = false,
) {
    /** One item for each thing it tells of, in the list and across restarts. */
    val key: String get() = content.key
}

/** The Moodle course an item is of. [courseNo] is empty for one the app cannot place. */
data class InboxCourse(val moodleId: Int, val courseNo: String, val name: String)

/** What an item tells of, which is what a tap opens. */
sealed interface InboxContent {
    val key: String

    data class Announcement(val discussionId: Int) : InboxContent {
        override val key get() = "announcement/$discussionId"
    }

    data class NewAssignment(val id: Int, val cmid: Int) : InboxContent {
        override val key get() = "assignment/$id"
    }

    data class Graded(val id: Int, val cmid: Int) : InboxContent {
        override val key get() = "graded/$id"
    }

    data class TermGrade(val term: String, val courseNo: String) : InboxContent {
        override val key get() = "termGrade/$term/$courseNo"
    }

    /** A student asks to be pen pals; [id] is the request's. */
    data class PenPalRequest(val id: String) : InboxContent {
        override val key get() = "penPalRequest/$id"
    }

    /** Another student's step made them pen pals; [id] is the pairing's. */
    data class PenPalPaired(val id: String) : InboxContent {
        override val key get() = "penPalPaired/$id"
    }
}

/** The assignment an item is about, given or graded. */
val InboxItem.assignmentId: Int?
    get() = when (val content = content) {
        is InboxContent.NewAssignment -> content.id
        is InboxContent.Graded -> content.id
        is InboxContent.Announcement, is InboxContent.TermGrade,
        is InboxContent.PenPalRequest, is InboxContent.PenPalPaired -> null
    }

/** Where items come from, each with its own first read. [stored] is what the file calls it. */
enum class InboxSource(val stored: String) {
    ASSIGNMENTS("assignments"),
    GRADES("grades"),
    MOODLE_NOTIFICATIONS("moodleNotifications"),
    PEN_PAL_REQUESTS("penPalRequests"),
    PEN_PALS("penPals"),
}
