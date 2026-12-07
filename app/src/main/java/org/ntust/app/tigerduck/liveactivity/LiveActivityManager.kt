package org.ntust.app.tigerduck.liveactivity

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.ntust.app.tigerduck.BuildConfig
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.auth.session.AccountSession
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.coursechanges.CourseChangeStore
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.timeline.CourseChanges
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.notification.ClassPreparingNotificationScheduler
import org.ntust.app.tigerduck.notification.ClassReminderAlarms
import org.ntust.app.tigerduck.notification.ClassReminderSettings
import org.ntust.app.tigerduck.notification.ClassReminders
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.shared.clock.AppClock
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Coordinates the Android Live Update experience — analogous to the iOS
 * `LiveActivityCoordinator`. Owns no state itself; loads cached courses /
 * assignments on every refresh, asks the resolver what should be shown, and
 * forwards the result to the notifier.
 *
 * [courseChanges] is the school's course changes feed each refresh reads,
 * and [courseChangesUpdated] brings a refresh with each new one; with no
 * feed, [CourseChanges.EMPTY], every class runs as the timetable has it.
 */
@OptIn(StartsAccountWork::class)
@Singleton
class LiveActivityManager internal constructor(
    private val preferences: LiveActivityPreferences,
    private val notifier: LiveActivityNotifier,
    private val dataCache: DataCache,
    private val isSignedIn: () -> Boolean,
    private val appPrefs: AppPreferences,
    private val classPreparingScheduler: ClassReminderAlarms,
    private val academicCalendar: org.ntust.app.tigerduck.academic.AcademicCalendarStore,
    private val boundaryScheduler: LiveActivityBoundaryScheduler,
    private val appScope: CoroutineScope,
    private val courseChanges: () -> CourseChanges = { CourseChanges.EMPTY },
    private val courseChangesUpdated: Flow<CourseChanges> = emptyFlow(),
    private val storedStudentId: () -> String? = { null },
    /** The school session, which a refresh runs on. The default is one of its own, for tests not about it. */
    private val session: AccountSession = AccountSession(SignInSeries(), appScope),
    private val accentChanges: Flow<Unit> = LiveUpdateSegments.accentChanges,
    private val wakeMonitor: LiveUpdateWakeObserver = LiveUpdateWakeObserver.NO_OP,
) {
    // The real entry point, which Hilt calls. The primary constructor takes
    // the sign-in state and the class reminder alarms as plain types, so
    // LiveActivityManagerTest and LiveActivityManagerRestartTest can build the
    // real manager around a fake scheduler without AuthService's dependency
    // graph. Same split as LiveActivityPreferences and NotificationSettingsSync.
    @Inject constructor(
        preferences: LiveActivityPreferences,
        notifier: LiveActivityNotifier,
        dataCache: DataCache,
        authService: AuthService,
        appPrefs: AppPreferences,
        classPreparingScheduler: ClassPreparingNotificationScheduler,
        academicCalendar: org.ntust.app.tigerduck.academic.AcademicCalendarStore,
        boundaryScheduler: LiveActivityBoundaryScheduler,
        @ApplicationScope appScope: CoroutineScope,
        courseChangeStore: CourseChangeStore,
        sessions: AccountSessions,
        wakeMonitor: LiveUpdateWakeMonitor,
    ) : this(
        preferences = preferences,
        notifier = notifier,
        dataCache = dataCache,
        // authState, not a session-liveness check; see refreshLocked.
        isSignedIn = { authService.authState.value },
        appPrefs = appPrefs,
        classPreparingScheduler = classPreparingScheduler,
        academicCalendar = academicCalendar,
        boundaryScheduler = boundaryScheduler,
        appScope = appScope,
        courseChanges = courseChangeStore::current,
        // Cold, so the store reads its copy from disk once this is collected
        // on the app's scope, not as the manager is injected on the main thread.
        courseChangesUpdated = flow { emitAll(courseChangeStore.changes) },
        storedStudentId = { authService.storedStudentId },
        session = sessions.school,
        wakeMonitor = wakeMonitor,
    )

    private val resolver = LiveActivityResolver()
    private val scope = appScope + SupervisorJob(appScope.coroutineContext[Job])
    private var refreshJob: Job? = null

    // One refresh at a time. The two boundary alarms can land together — a
    // minute change held while the phone slept fires as it wakes for the
    // other — and two posts racing would both take the scenario for new and
    // chime twice.
    private val refreshLock = Mutex()

    init {
        // Kept for the life of the process, signed in or not: a refresh while nobody is signed in
        // only takes everything down.
        scope.launch {
            // And on every write of the ignored, marked-done and ignored-course
            // sets: the resolver only sees what is still outstanding. And on a
            // change to the class reminder's settings, which this arms. And on
            // a new course changes feed: a class it cancels, moves or puts in
            // another room changes the Live Update, its boundaries and the
            // reminders.
            merge(
                preferences.changeEvent,
                dataCache.assignmentMarksVersion.drop(1),
                appPrefs.classReminderSettingsChanged,
                courseChangesUpdated.drop(1),
            ).collect { refresh() }
        }
        // A new gradient for the Live Update redraws it quietly: nothing about the class changed.
        scope.launch { accentChanges.collect { refresh(quiet = true) } }
    }

    /**
     * Recompute the scenario and push the result to the notifier.
     *
     * [quiet] is for a redraw nobody should hear, such as a change of
     * language; see [LiveActivityNotifier.apply].
     *
     * [afterWake] is for the redraw as the screen comes on ([LiveUpdateWakeMonitor]).
     * A change of scenario it finds whose new scenario began over a minute ago
     * ([changedLongAgo]) happened while the screen was off, and it posts that without a
     * chime. One only just crossed still sounds, as the boundary alarm itself would.
     *
     * On the session, so the sign-in's end stops it. Nothing shows while the session is closed
     * and [stop] has taken it all down, so a refresh then has nothing to do and does not run.
     */
    fun refresh(quiet: Boolean = false, afterWake: Boolean = false) {
        refreshJob?.cancel()
        refreshJob = session.launch { refreshInternal(quiet, afterWake) }
    }

    /**
     * Refresh synchronously in the caller coroutine.
     * Used by background workers so scheduling completes before doWork() returns.
     */
    suspend fun refreshAndWait() {
        refreshJob?.cancelAndJoin()
        refreshInternal()
    }

    /**
     * Takes the Live Update, the class reminders and their alarms down at
     * sign-out. The manager itself stays up: it used to stop for the rest of
     * the process, so after signing in again only a restart brought the Live
     * Update back. A refresh still running takes down what it armed as it ends.
     */
    fun stop() {
        wakeMonitor.setActive(false)
        boundaryScheduler.cancel()
        notifier.cancel()
        classPreparingScheduler.cancelAllTracked()
        refresh()
    }

    /**
     * Re-arms a fallback wake-up alarm after a boundary refresh fails or times
     * out, so one transient error does not leave the alarm chain dead. An
     * alarm of its own, so a boundary armed sooner still fires on time; see
     * [LiveActivityBoundaryScheduler.scheduleRetryAt].
     */
    internal fun scheduleRetryAfterFailure() {
        val active = preferences.isEnabled || appPrefs.classReminderEnabled
        if (!active || !isSignedIn() || !session.current.isCurrent) return
        boundaryScheduler.scheduleRetryAt(AppClock.nowMillis() + LIVE_UPDATE_RETRY_DELAY_MS)
    }

    private suspend fun refreshInternal(quiet: Boolean = false, afterWake: Boolean = false) = refreshLock.withLock {
        // Before the state: a sign-out in between ends what this refresh would post.
        val signIn = session.current
        try {
            // A retry left by an earlier failure goes only once all it would restore is back: the Live
            // Update, its boundary and the class reminders. A refresh that skipped the reminders keeps
            // one, as a failure does.
            if (refreshLocked(signIn, quiet, afterWake)) boundaryScheduler.cancelRetry() else scheduleRetryAfterFailure()
        } finally {
            // What it armed past the sign-out's stop. The next sign-in's refresh waits for this lock.
            if (!signIn.isCurrent) {
                wakeMonitor.setActive(false)
                boundaryScheduler.cancel()
                classPreparingScheduler.cancelAllTracked()
            }
        }
    }

    /** Whether everything a retry would restore is in place; see [armClassReminders]. */
    private suspend fun refreshLocked(signIn: SignIn, quiet: Boolean, afterWake: Boolean): Boolean {
        // authState, not a session-liveness check: everything below reads local JSON and the
        // academic calendar, so what matters is whether a user is signed in at all. The cookie
        // jar is in-memory: gating on it stopped the Live Update after every reboot or kill.
        val signedIn = isSignedIn()
        // Before anything is loaded: the account the courses read below belong to. Read with the
        // sign-in state: logout clears the stored ID a moment before it lowers authState, and a
        // refresh in that gap sees both "signed in" and no ID.
        val account = runCatching { storedStudentId() }
        // Classes do not meet on a school holiday, nor before 開學 — 選課 fills the timetable
        // weeks ahead of the term, so having courses is not evidence that classes have started.
        // Neither the chip nor the class-preparing alarm should surface one on such a day. Read
        // once and used for both so a flip between the two calls cannot leave them disagreeing.
        val calendar = academicCalendar.current()
        val optedIn = academicCalendar.optedInHolidayIds
        // 翹課 parked — see DataCache's skipped-dates section. Not read, so
        // pre-v2.0.1 marks can't suppress a class the user can no longer unskip.
        val skipped = emptyMap<String, List<String>>()
        // val skipped = dataCache.loadSkippedDates()

        // Before the Live Update's own gate: class reminders have a switch of
        // their own and no longer stop with the Live Update.
        val reminders = armClassReminders(signedIn, account, skipped, calendar, optedIn)
        // And whatever the Live Update shows: with a due-soon assignment
        // shown first, the switch to "in class" that cleared these may never
        // come. The boundary alarm at class start brings a refresh here,
        // with the Live Update off too (see below).
        notifier.clearStartedClassBanners(AppClock.nowMillis())

        if (!preferences.isEnabled || !signedIn) {
            // The other silent way to get no Live Update. Signing out stops it
            // just as completely as the feature toggle, and neither says so
            // anywhere.
            if (BuildConfig.DEBUG) Log.d(TAG, "no live update: enabled=${preferences.isEnabled} signedIn=$signedIn")
            wakeMonitor.setActive(false)
            notifier.cancel()
            // With no Live Update to follow, the boundary alarm is kept only
            // for the class reminders: to clear a reminder's banner when its
            // class begins, as the banner's own timeout is a hint that can
            // come late, and to arm them again when a term begins or ends.
            boundaryScheduler.cancel()
            reminderWakeAt(AppClock.nowMillis(), reminders.wake)?.let(boundaryScheduler::scheduleAt)
            return reminders.inPlace
        }
        val now = Date(AppClock.nowMillis())
        val today = AppClock.localDateTime().toLocalDate()
        val quietToday = calendar.isQuietDay(today, optedIn)
        // Emptying the list is what gates the resolver, which is pure and
        // takes no calendar of its own — and scheduleBoundaryRefresh reads the
        // same list, so no boundary alarm is armed for a quiet day either.
        val courses = if (quietToday) emptyList() else dataCache.loadCourses()
        val assignments = dataCache.loadOutstandingAssignments()
        // Read once, so the snapshot and its boundaries see the same classes.
        val changes = courseChanges()

        val snapshot = resolver.resolve(
            courses = courses,
            assignments = assignments,
            skippedDates = skipped,
            preferences = preferences,
            accentHex = appPrefs.accentColorHex,
            now = now,
            changes = changes,
            online = notifier.localizedContext().getString(org.ntust.app.tigerduck.R.string.course_change_online),
        )?.copy(accentGradient = LiveUpdateSegments.accentOf(appPrefs))
        // "The resolver looked and found nothing", not the bail-outs above: a wrong timetable,
        // not a wrong clock, when a simulated class fails to show.
        if (BuildConfig.DEBUG && snapshot == null) {
            Log.d(TAG, "no live update at $now: courses=${courses.size} assignments=${assignments.size} quietToday=$quietToday")
        }
        // In one step with the sign-in's end: nothing goes up after it, or the sign-out's stop follows.
        val spelledOut = signIn.ifCurrent { notifier.apply(snapshot, quiet, afterWake && changedLongAgo(snapshot, now)) } ?: return false

        scheduleBoundaryRefresh(snapshot, courses, assignments, skipped, changes, now, spelledOut, calendar.termFlipMillis())
        return reminders.inPlace
    }

    /**
     * Keeps the class reminder alarms in step with the course list and the
     * class reminder's own switch and lead time ([ClassReminders]), so a
     * reminder fires even while the app is closed. Signing out cancels them.
     *
     * [Reminders.wake] is when they next need a refresh, or null when none are
     * armed: the start of the next class they cover (see
     * [ClassReminderAlarms.scheduleAll]), or the next 開學 or 結業 if that
     * comes first.
     */
    private suspend fun armClassReminders(
        signedIn: Boolean,
        account: Result<String?>,
        skipped: Map<String, List<String>>,
        calendar: org.ntust.app.tigerduck.academic.AcademicCalendar,
        optedIn: Set<Int>,
    ): Reminders {
        val settings = ClassReminderSettings(appPrefs.classReminderEnabled, appPrefs.classReminderLeadMinutes)
        val leadSec = ClassReminders.leadSecondsToArm(settings, signedIn)
        // An account that cannot be read stops only the class reminders: what is armed stays, and
        // the rest of the refresh is the Live Update's own. Wanted, they are owed a retry.
        val startedFor = account.getOrElse { return Reminders(wake = null, inPlace = leadSec == null) }
        // Signed in with no student ID, and not the demo account: a sign-out under way. Alarms
        // armed now would carry no student, and the receiver could not tell whose they are.
        val leaving = signedIn && startedFor == null && !session.isDemo
        if (leadSec == null || leaving) {
            classPreparingScheduler.cancelAllTracked()
            return Reminders(wake = null, inPlace = true)
        }
        // Every term the days ahead fall in, not just the one loadCourses()
        // shows: in the last days of a break that is still the old term, and
        // its timetable is not the new one's. Full course lists, never ones
        // emptied for a quiet day: the scheduler reaches ten days ahead and
        // does its own per-day check, so handing it today's emptiness would
        // cancel next week's reminders too.
        val today = AppClock.localDateTime().toLocalDate()
        val armed = classPreparingScheduler.scheduleAll(
            coursesByTerm = ClassPreparingNotificationScheduler.termsAhead(calendar, today)
                .associateWith { dataCache.loadCourses(it) },
            skippedDates = skipped,
            leadTimeSec = leadSec,
            calendar = calendar,
            optedInHolidayIds = optedIn,
            startedFor = startedFor,
        )
        // Nothing else announces a term flip, and the days past it are armed
        // from whatever that term had cached by now; see
        // AcademicCalendar.termFlipMillis.
        val nextTermFlip = calendar.termFlipMillis().filter { it > AppClock.nowMillis() }.minOrNull()
        return Reminders(wake = listOfNotNull(armed.nextClassStart, nextTermFlip).minOrNull(), inPlace = armed.inPlace)
    }

    /**
     * What [armClassReminders] left: when the reminders next need a refresh, and whether they are
     * as the settings want them, armed or not needed. False when they are wanted and the account
     * could not be read, here or by the scheduler ([ClassReminderAlarms.Armed.inPlace]), which keeps
     * a retry.
     */
    private class Reminders(val wake: Long?, val inPlace: Boolean)

    /**
     * [spelledOut] is [LiveActivityNotifier.apply]'s answer: a countdown is
     * showing as text, which nothing redraws until it is posted again.
     */
    private fun scheduleBoundaryRefresh(
        snapshot: LiveActivitySnapshot?,
        courses: List<org.ntust.app.tigerduck.shared.Course>,
        assignments: List<org.ntust.app.tigerduck.data.model.Assignment>,
        skippedDates: Map<String, List<String>>,
        changes: CourseChanges,
        now: Date,
        spelledOut: Boolean,
        termFlips: List<Long>,
    ) {
        // Some islands show the countdown as text they never redraw — see
        // LiveActivityNotifier.showsStaticCountdown — so there each change of
        // the displayed minute needs a post of its own. Other chips tick alone.
        // A frozen debug clock never reaches the next minute: every post
        // would arm the same few seconds ahead again, in a loop. The screen
        // coming on can redraw the text sooner, when the process is up to hear
        // it; LiveUpdateWakeMonitor has when it is not.
        val target = snapshot?.countdownTarget?.time
        val watchStaticClock = spelledOut && !AppClock.isFrozen()
        wakeMonitor.setActive(watchStaticClock) { refresh(quiet = true, afterWake = true) }
        boundaryScheduler.scheduleMinuteChangeAt(
            target?.takeIf { watchStaticClock && it > now.time }
                ?.let { minuteChangeTriggerAt(it, now.time) }
        )

        val candidates = boundaryCandidates(
            snapshot = snapshot,
            firstSlot = resolver.todaySlotsAfter(courses, now, skippedDates, changes).firstOrNull(),
            assignments = assignments,
            now = now,
            classPrepLeadMs = preferences.classPreparingLeadTimeSec * 1000,
            assignmentLeadMs = preferences.assignmentLeadTimeSec * 1000,
        )
        // And 開學 and 結業, which change what today shows and which term the
        // class reminders are armed from, with nothing to announce them.
        boundaryScheduler.scheduleAt(boundaryTriggerAt(now.time, candidates, termFlips))
    }

    private companion object {
        private const val TAG = "LiveActivity"
    }
}
