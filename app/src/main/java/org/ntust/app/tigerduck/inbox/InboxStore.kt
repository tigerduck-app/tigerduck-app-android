package org.ntust.app.tigerduck.inbox

import android.content.Context
import android.content.SharedPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.ntust.app.tigerduck.auth.session.AccountScoped
import org.ntust.app.tigerduck.data.model.GradeStatus
import org.ntust.app.tigerduck.data.model.ScoreReport
import org.ntust.app.tigerduck.network.model.moodle.MoodleAssignmentRecord
import org.ntust.app.tigerduck.network.moodle.MoodleNotification
import org.ntust.app.tigerduck.shared.account.SignIn
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What the notifications page lists, kept on this phone alone, as the iPhone's `InboxStore`: read
 * marks change nothing on Moodle. Every write names its sign-in, and one that has ended writes
 * nothing.
 */
@Singleton
class InboxStore internal constructor(
    private val prefs: SharedPreferences,
    private val notifier: InboxNotices,
) : AccountScoped {
    @Inject constructor(@ApplicationContext context: Context, notifier: InboxNotifier) :
        this(context.getSharedPreferences("inbox", Context.MODE_PRIVATE), notifier)

    private val lock = Any()
    private var holds = 0

    /** Whether a refresh of those that overlap ran to its end. */
    private var anyFinished = false

    // Lazy, so injecting the store on the app's start costs no disk read.
    private val _document: MutableStateFlow<InboxDocument> by lazy {
        MutableStateFlow(prefs.getString(KEY_DOCUMENT, null)?.let(InboxJson::decode) ?: InboxDocument())
    }

    val document: StateFlow<InboxDocument> get() = _document.asStateFlow()

    fun update(signIn: SignIn, change: (InboxDocument) -> InboxDocument) {
        signIn.ifCurrent { synchronized(lock) { write(change(_document.value)) } }
    }

    private fun write(changed: InboxDocument) {
        if (changed == _document.value) return
        _document.value = changed
        prefs.edit().putString(KEY_DOCUMENT, InboxJson.encode(changed)).apply()
    }

    /** At the school's sign-out ([org.ntust.app.tigerduck.auth.session.SchoolStores]). */
    override fun forgetAccount() {
        synchronized(lock) {
            _document.value = InboxDocument()
            prefs.edit().remove(KEY_DOCUMENT).apply()
        }
        notifier.cancel()
    }

    /**
     * Keeps news back while [refresh] runs, so refreshes that overlap tell theirs in one
     * notification. News of one cut short waits for the next, unless another finished beside it.
     */
    suspend fun holdingNews(signIn: SignIn, refresh: suspend () -> Unit) {
        synchronized(lock) { holds += 1 }
        try {
            refresh()
            synchronized(lock) { anyFinished = true }
        } finally {
            val tells = synchronized(lock) {
                holds -= 1
                (holds == 0 && anyFinished).also { if (holds == 0) anyFinished = false }
            }
            if (tells) tellNews(signIn)
        }
    }

    private fun tellNews(signIn: SignIn) {
        signIn.ifCurrent {
            val news = synchronized(lock) {
                val told = _document.value
                write(told.copy(untold = emptySet()))
                told.items.filter { it.key in told.untold && !it.isRead }
            }
            // Under the sign-in, so a sign-out that takes the notification down comes after it.
            if (news.isNotEmpty()) notifier.tell(news)
        }
    }

    fun setRead(isRead: Boolean, signIn: SignIn, matches: (InboxItem) -> Boolean) = update(signIn) { it.marking(isRead, matches) }

    /** Keeps the items that [matches] read until cancelled, those listed meanwhile included. */
    suspend fun keepingRead(signIn: SignIn, matches: (InboxItem) -> Boolean) = document
        .map { document -> document.items.any { !it.isRead && matches(it) } }.distinctUntilChanged()
        .collect { isUnread -> if (isUnread) setRead(true, signIn, matches) }

    /** Lists the new of [records], an assignment round's. [about] gives its course, and whether nothing is left to do for it. */
    fun noteAssignments(
        records: List<MoodleAssignmentRecord>, nowMs: Long, signIn: SignIn, about: (MoodleAssignmentRecord) -> Pair<InboxCourse, Boolean>?,
    ) = update(signIn) { document ->
        document.taking(records, InboxSource.ASSIGNMENTS, nowMs, { it.assignId.toString() }) { record, lastRead ->
            about(record)?.let { (course, isDone) ->
                InboxItem(
                    InboxContent.NewAssignment(record.assignId, record.cmid), record.name, course,
                    atMs = givenAt(record.modified, lastRead, nowMs), isRead = isDone,
                )
            }
        }
    }

    /** Lists the grades the school gave since the last report, which tells no dates. */
    fun noteGrades(report: ScoreReport, nowMs: Long, signIn: SignIn) {
        if (report.courses.isEmpty()) return
        val graded = report.courses.filter { it.status == GradeStatus.GRADED || it.status == GradeStatus.PASS_FAIL_GRADED }
        fun key(course: org.ntust.app.tigerduck.data.model.CourseGrade) = "${course.manualGradeKey}-${course.grade}"
        val given = graded.mapTo(HashSet(), ::key)
        update(signIn) { document ->
            // A grade changed and changed back is news again.
            document.forgetting(InboxSource.GRADES) { seen -> seen !in given && graded.any { seen.startsWith("${it.manualGradeKey}-") } }
                .taking(graded, InboxSource.GRADES, nowMs, ::key) { course, lastRead ->
                    if (lastRead == null) return@taking null
                    InboxItem(InboxContent.TermGrade(course.term, course.code), course.name, detail = course.grade, atMs = nowMs)
                }
        }
    }

    /** Lists [notifications] but the posts of forums that are not a course's announcements. */
    fun noteNotifications(
        notifications: List<MoodleNotification>, courses: Map<Int, InboxCourse>, isNewsForum: Map<Int, Boolean>, nowMs: Long, signIn: SignIn,
    ) = update(signIn) { document ->
        val forums = document.isNewsForum + isNewsForum
        document.copy(isNewsForum = forums, courses = document.courses + courses)
            .taking(notifications, InboxSource.MOODLE_NOTIFICATIONS, nowMs, { it.key }) { notification, _ ->
                val courseId = notification.courseId ?: return@taking null
                val content = notification.content(forums) ?: return@taking null
                InboxItem(
                    content, notification.name, courses[courseId] ?: document.courses[courseId] ?: InboxCourse(courseId, "", ""),
                    atMs = notification.atMs, isRead = notification.isRead,
                )
            }
    }

    companion object {
        private const val KEY_DOCUMENT = "document"

        /** Moodle tells when an assignment was last changed ([modified], in seconds), not when students could first see it. */
        internal fun givenAt(modified: Long?, lastRead: Long?, nowMs: Long): Long =
            modified?.let { it * 1000 }?.takeIf { it > (lastRead ?: 0) }?.coerceAtMost(nowMs) ?: nowMs
    }
}

internal val MoodleNotification.key: String get() = id.toString()

/** What it lists as; null for a post of a forum that is not, or not known to be, a course's announcements. */
internal fun MoodleNotification.content(isNewsForum: Map<Int, Boolean>): InboxContent? = when (val subject = subject) {
    is MoodleNotification.Subject.Graded -> InboxContent.Graded(subject.assignmentId, subject.cmid)
    is MoodleNotification.Subject.Discussion ->
        InboxContent.Announcement(subject.id).takeIf { isNewsForum[subject.forumId] == true }
}
