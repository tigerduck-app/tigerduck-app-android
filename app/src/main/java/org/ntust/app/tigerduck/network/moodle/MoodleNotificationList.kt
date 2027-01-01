package org.ntust.app.tigerduck.network.moodle

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.ntust.app.tigerduck.network.MoodleService
import org.ntust.app.tigerduck.network.MoodleWebserviceError
import org.ntust.app.tigerduck.network.decodeHtmlEntities
import org.ntust.app.tigerduck.network.model.MoodleEnrolledCourse
import org.ntust.app.tigerduck.network.model.moodle.MoodleForum
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInBound
import javax.inject.Inject
import javax.inject.Singleton

/** One of the student's Moodle notifications that tells of a forum post or of a grade. */
data class MoodleNotification(
    val id: Int,
    val subject: Subject,
    val courseId: Int?,
    val name: String,
    val atMs: Long,
    val isRead: Boolean,
) {
    sealed interface Subject {
        data class Discussion(val id: Int, val forumId: Int) : Subject
        data class Graded(val assignmentId: Int, val cmid: Int) : Subject
    }

    val forumId: Int? get() = (subject as? Subject.Discussion)?.forumId
}

/**
 * The student's own newest Moodle notifications, as iOS's `MoodleNotificationListService`. Marks
 * none as read on Moodle, and never renews the token for the list, which could post the password.
 */
@Singleton
class MoodleNotificationList internal constructor(
    private val webservice: MoodleWebservice,
    private val now: () -> Long,
) {
    @Inject constructor(webservice: MoodleWebservice) : this(webservice, android.os.SystemClock::elapsedRealtime)

    private class Answer(val atMs: Long, val list: List<MoodleNotification>)

    private val last = SignInBound<Answer?>(null)
    private val asking = Mutex()

    /** The newest first. An answer less than a minute old serves again, unless [fresh]. */
    suspend fun latest(signIn: SignIn, fresh: Boolean = false): List<MoodleNotification> = asking.withLock {
        last.value?.takeIf { !fresh && signIn.isCurrent && now() - it.atMs < ANSWER_FRESH_MS }?.let { return@withLock it.list }
        val list = webservice.withStoredToken(signIn) { token ->
            parse(
                webservice.call(
                    FUNCTION, token,
                    // User 0 is the token's own.
                    listOf("useridto" to "0", "newestfirst" to "1", "limit" to "50", "offset" to "0"),
                ),
            )
        }
        last.set(Answer(now(), list), signIn)
        list
    }

    /** The forums of [courseIds], which tell a course's announcements from its other forums. */
    suspend fun forums(courseIds: List<Int>, signIn: SignIn): List<MoodleForum> = webservice.withStoredToken(signIn) { token ->
        MoodleJson.forums(
            webservice.call(MoodleCourseApi.FORUMS_FUNCTION, token, courseIds.mapIndexed { index, id -> "courseids[$index]" to id.toString() }),
        )
    }

    /** Every course the student is in on Moodle, which names the course a notification only numbers. */
    suspend fun courses(signIn: SignIn): List<MoodleEnrolledCourse> = webservice.withStoredToken(signIn) { token ->
        val user = webservice.siteInfo(token).userId.toString()
        MoodleService.decodeEnrolledCourses(webservice.call(MoodleCourseApi.USERS_COURSES_FUNCTION, token, listOf("userid" to user)).toString())
    }

    companion object {
        const val FUNCTION = "message_popup_get_popup_notifications"
        private const val ANSWER_FRESH_MS = 60_000L
        private val GRADED = setOf("feedbackavailable", "feedbackavailableanon")

        internal fun parse(json: JsonElement): List<MoodleNotification> {
            val list = json.objOrNull()?.get("notifications")?.takeIf { it.isJsonArray }?.asJsonArray
                ?: throw MoodleWebserviceError.MalformedResponse("$FUNCTION without notifications")
            return list.mapNotNull { it.objOrNull()?.let(::notification) }
        }

        private fun notification(row: JsonObject): MoodleNotification? {
            val fields = row.str("customdata")
                ?.let { runCatching { JsonParser.parseString(it) }.getOrNull() }?.objOrNull() ?: return null
            return MoodleNotification(
                id = row.int("id") ?: return null,
                subject = subject(row.str("component"), fields) ?: return null,
                courseId = fields.id("courseid"),
                name = row.str("contexturlname").orEmpty().decodeHtmlEntities(),
                atMs = (row.long("timecreated") ?: 0) * 1000,
                isRead = row.bool("read") == true,
            )
        }

        private fun subject(component: String?, fields: JsonObject): MoodleNotification.Subject? {
            val instance = fields.id("instance") ?: return null
            return when (component) {
                "mod_forum" -> fields.id("discussionid")?.let { MoodleNotification.Subject.Discussion(it, forumId = instance) }
                "mod_assign" -> fields.id("cmid")?.takeIf { fields.str("messagetype") in GRADED }
                    ?.let { MoodleNotification.Subject.Graded(instance, cmid = it) }
                else -> null
            }
        }

        /** Moodle writes the ids as numbers or as strings of digits, by the site's database driver. */
        private fun JsonObject.id(name: String): Int? =
            get(name)?.takeIf { it.isJsonPrimitive }?.asString?.toIntOrNull()?.takeIf { it > 0 }
    }
}
