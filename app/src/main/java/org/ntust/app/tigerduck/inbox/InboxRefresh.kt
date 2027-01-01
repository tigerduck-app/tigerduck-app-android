package org.ntust.app.tigerduck.inbox

import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.ntust.app.tigerduck.data.CourseRosterMerge
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.moodle.MoodleAhead
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.CredentialManager
import org.ntust.app.tigerduck.demo.asksTheSchool
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.network.MoodleCourseIds
import org.ntust.app.tigerduck.liveactivity.LiveActivityManager
import org.ntust.app.tigerduck.network.MoodleService
import org.ntust.app.tigerduck.network.NtustScoreService
import org.ntust.app.tigerduck.network.decodeHtmlEntities
import org.ntust.app.tigerduck.network.model.MoodleEnrolledCourse
import org.ntust.app.tigerduck.network.moodle.MoodleNotification
import org.ntust.app.tigerduck.network.moodle.MoodleNotificationList
import org.ntust.app.tigerduck.notification.AssignmentNotificationScheduler
import org.ntust.app.tigerduck.push.PushApiClient
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.sync.SchoolUploads
import org.ntust.app.tigerduck.sync.SyncPolicies
import org.ntust.app.tigerduck.util.logSummary
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** Who asks for the grades, and how long after the last ask they may go again. */
internal enum class GradesCheck(val everyMs: Long) {
    IN_APP(30.minutes.inWholeMilliseconds),
    PULL(5.minutes.inWholeMilliseconds),
    BACKGROUND(6.hours.inWholeMilliseconds),
}

/**
 * Finds what is new for the notifications page, as the iPhone's `InboxRefresh`: the student's own
 * Moodle notifications, which nothing else reads, and the assignments and the grades, which it
 * compares as this phone keeps them, whichever page fetched them.
 *
 * Nobody waits for it but the page itself, so it posts no password and renews no token: with the
 * token or the school session gone, it lists what it can and leaves the rest for the next time.
 */
@Singleton
class InboxRefresh @Inject constructor(
    private val store: InboxStore,
    private val notifier: InboxNotifier,
    private val notifications: MoodleNotificationList,
    private val moodleService: MoodleService,
    private val scores: NtustScoreService,
    private val dataCache: DataCache,
    private val credentials: CredentialManager,
    private val prefs: AppPreferences,
    private val uploads: SchoolUploads,
    private val backend: PushApiClient,
    private val reminders: AssignmentNotificationScheduler,
    private val liveActivity: LiveActivityManager,
    private val ahead: MoodleAhead,
    @param:ApplicationScope private val scope: CoroutineScope,
) {
    private val notingGrades = Mutex()

    /** [run] on the application scope, then the backend's report, then what course pages can have ready. */
    fun start(signIn: SignIn, pulled: Boolean = false) {
        if (!signIn.asksTheSchool) return
        scope.launch {
            run(signIn, pulled)
            report(signIn)
            ahead.start(signIn)
        }
    }

    /**
     * [start]s after each refresh of the school's data while the app is in front, whichever page it
     * ran for; the background worker asks for itself ([runInBackground]).
     */
    fun follow(signIn: () -> SignIn) {
        scope.launch {
            dataCache.backgroundSyncVersion.drop(1).collect {
                if (ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) start(signIn())
            }
        }
    }

    /** The grades are on the screen: those kept are listed if they were not, and read. */
    fun scoresSeen(signIn: SignIn) {
        scope.launch {
            store.holdingNews(signIn) {
                if (signIn.asksTheSchool) noteGrades(signIn)
                store.setRead(true, signIn) { it.content is InboxContent.TermGrade }
            }
        }
    }

    suspend fun run(signIn: SignIn, pulled: Boolean = false) {
        if (!signIn.asksTheSchool) return
        store.holdingNews(signIn) { read(signIn, if (pulled) GradesCheck.PULL else GradesCheck.IN_APP) }
    }

    /** The background worker's, only when a notification could tell what it finds. */
    suspend fun runInBackground(signIn: SignIn) {
        if (!signIn.asksTheSchool || !notifier.canTell) return
        store.holdingNews(signIn) { read(signIn, GradesCheck.BACKGROUND) }
    }

    /** The page's pull: the assignments asked again too. */
    suspend fun pull(signIn: SignIn) {
        if (!signIn.asksTheSchool) return
        store.holdingNews(signIn) {
            attempting("assignments") { fetchAssignments(signIn) }
            read(signIn, GradesCheck.PULL)
        }
    }

    private suspend fun read(signIn: SignIn, check: GradesCheck) = coroutineScope {
        noteKept(signIn)
        launch { attempting("notifications") { readNotifications(signIn, fresh = check == GradesCheck.PULL) } }
        launch { attempting("grades") { readGrades(signIn, check) } }
    }

    /** Compares the assignments and the grades as they are kept now with what was told. */
    private suspend fun noteKept(signIn: SignIn) {
        noteAssignments(signIn)
        noteGrades(signIn)
    }

    /** One at a time, each on the report kept at its turn: an older one noted after a newer would take its grades back. */
    private suspend fun noteGrades(signIn: SignIn) = notingGrades.withLock {
        val kept = credentials.ntustStudentId?.let { scores.cachedScoreReport(it)?.report } ?: return@withLock
        store.noteGrades(kept, AppClock.nowMillis(), signIn)
    }

    private suspend fun noteAssignments(signIn: SignIn) {
        // Until a round of this build's has landed, what is kept is no first read.
        if (prefs.schoolDataSyncedAtMs.value <= 0) return
        val records = dataCache.keptAssignmentRecords() ?: return
        val now = AppClock.nowMillis()
        val rows = dataCache.loadAssignments().associateBy { it.assignmentId }
        val outstanding = dataCache.loadOutstandingAssignments().mapTo(HashSet()) { it.assignmentId }
        // A round keeps its records before its rows: one without its row yet waits for the next look.
        store.noteAssignments(records.filter { it.assignId.toString() in rows }, now, signIn) { record ->
            val row = rows.getValue(record.assignId.toString())
            val isDone = row.assignmentId !in outstanding || row.studentDueDate?.before(Date(now)) == true
            InboxCourse(record.courseId, row.courseNo, row.courseName) to isDone
        }
    }

    private suspend fun readNotifications(signIn: SignIn, fresh: Boolean) {
        val now = AppClock.nowMillis()
        if (!fresh && !isDue(store.document.value.lastRead(InboxSource.MOODLE_NOTIFICATIONS), NOTIFICATIONS_EVERY_MS, now)) return
        val listed = notifications.latest(signIn, fresh)
        val document = store.document.value
        val new = listed.filter { !document.hasSeen(it.key, InboxSource.MOODLE_NOTIFICATIONS) }

        val ofUnknownForums = new.filter { notification -> notification.forumId?.let { it !in document.isNewsForum } == true }
        val courseIds = ofUnknownForums.mapNotNull { it.courseId }.distinct().sorted()
        val found = if (courseIds.isEmpty()) emptyMap() else notifications.forums(courseIds, signIn).associate { it.id to it.isNews }
        val isNewsForum = document.isNewsForum + found

        val listing = new.filter { it.content(isNewsForum) != null }
        val unnamed = listing.any { notification -> notification.courseId?.let { it !in document.courses } == true }
        val courses = if (unnamed) named(notifications.courses(signIn)) else emptyMap()
        store.noteNotifications(listed, courses, found, now, signIn)
    }

    /** [courses] as the class table numbers them: one held under another code goes by the code the student has. */
    private suspend fun named(courses: List<MoodleEnrolledCourse>): Map<Int, InboxCourse> {
        val held = dataCache.loadCourses().mapTo(HashSet()) { it.courseNo }
        return courses.associate {
            it.id to InboxCourse(it.id, MoodleCourseIds.assignmentCourseNo(it, held), MoodleService.courseName(it.fullname).decodeHtmlEntities())
        }
    }

    private suspend fun readGrades(signIn: SignIn, check: GradesCheck) {
        val studentId = credentials.ntustStudentId ?: return
        val now = AppClock.nowMillis()
        val keptAt = scores.cachedScoreReport(studentId)?.cachedAt?.time
        if (!gradesAreDue(check, store.document.value.gradesAskedAtMs, keptAt, now)) return
        // A yes counts as asked, however the request then ends.
        store.update(signIn) { it.copy(gradesAskedAtMs = now) }
        scores.fetchScoreReport(studentId, password = null, signIn, forceRefresh = check == GradesCheck.PULL)
        noteGrades(signIn)
    }

    private suspend fun fetchAssignments(signIn: SignIn) {
        moodleService.expireSharedResults()
        val courses = moodleService.fetchEnrolledCourses(thenAssignments = true)
        if (!signIn.isCurrent) return
        val answer = moodleService.fetchAssignments(courses)?.takeIf { it.signIn == signIn } ?: return
        val merged = CourseRosterMerge.assignmentsToStore(remote = answer.assignments, cached = dataCache.loadAssignments()) ?: return
        val written = moodleService.storeAssignments(merged, answer) ?: return
        uploads.assignments(written, answer.signIn) { Log.w(TAG, "uploadAssignments failed (non-fatal): ${it.logSummary()}") }
        // The reminders, the Live Update and the other pages follow the cache, as after every round.
        reminders.rescheduleFromCache(dataCache, prefs, signIn)
        liveActivity.refresh()
        dataCache.notifyBackgroundSyncComplete()
    }

    /**
     * Tells the backend which announcements the notifications name ([org.ntust.app.tigerduck.push.MoodleReportRequests]),
     * at most every half hour, only while the class table syncs, without which the backend holds no
     * course to read, and after this process's first pull.
     */
    private suspend fun report(signIn: SignIn) {
        val sends = { SyncPolicies(prefs).current.uploadsCourses && signIn.isCurrent }
        if (!sends()) return
        suspend fun send() = attempting("moodle report") {
            val now = AppClock.nowMillis()
            if (!sends() || !backend.moodleReports.canGo(signIn) || !isDue(store.document.value.reportAskedAtMs, REPORT_EVERY_MS, now)) return@attempting
            store.update(signIn) { it.copy(reportAskedAtMs = now) }
            if (!backend.moodleReports.areOn(signIn) || !sends()) return@attempting
            val discussions = notifications.latest(signIn).mapNotNull { it.subject as? MoodleNotification.Subject.Discussion }
                .filter { store.document.value.isNewsForum[it.forumId] == true }
            if (discussions.isNotEmpty() && sends()) backend.moodleReports.send(discussions, signIn)
        }
        uploads.afterFirstPull(signIn, "moodle report", now = { send() }, later = { send() })
    }

    /** [work], whose failure is left for the next time: nobody asked for it. */
    private suspend fun attempting(what: String, work: suspend () -> Unit) {
        try {
            work()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "$what not read: ${e.logSummary()}")
        }
    }

    internal companion object {
        private const val TAG = "InboxRefresh"
        private val NOTIFICATIONS_EVERY_MS = 5.minutes.inWholeMilliseconds
        private val REPORT_EVERY_MS = 30.minutes.inWholeMilliseconds
        private val REPORT_KEPT_MS = 24.hours.inWholeMilliseconds

        /** Whether [everyMs] has passed since [last]; at once for never, and under a clock set back. */
        fun isDue(last: Long?, everyMs: Long, now: Long): Boolean = last == null || now < last || now - last >= everyMs

        /** Only a pull asks while the kept report, of [keptAt], is less than a day old. */
        fun gradesAreDue(check: GradesCheck, askedAt: Long?, keptAt: Long?, now: Long): Boolean =
            isDue(askedAt, check.everyMs, now) && isDue(keptAt, if (check == GradesCheck.PULL) check.everyMs else REPORT_KEPT_MS, now)
    }
}
