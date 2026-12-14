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
import org.ntust.app.tigerduck.notification.SystemPermissions
import org.ntust.app.tigerduck.notification.liveUpdatesBlockedByBackground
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
    private val academicCalendar: org.ntust.app.tigerduck.academic.AcademicCalendarStore,
    private val boundaryScheduler: LiveActivityBoundaryScheduler,
    private val appScope: CoroutineScope,
    private val courseChanges: () -> CourseChanges = { CourseChanges.EMPTY },
    private val courseChangesUpdated: Flow<CourseChanges> = emptyFlow(),
    /** The school session, which a refresh runs on. The default is one of its own, for tests not about it. */
    private val session: AccountSession = AccountSession(SignInSeries(), appScope),
    private val accentChanges: Flow<Unit> = LiveUpdateSegments.accentChanges,
    private val wakeMonitor: LiveUpdateWakeObserver = LiveUpdateWakeObserver.NO_OP,
    /** vivo's or OPPO's own battery manager holding the app back, where that was measured to stall it. */
    private val heldBackInBackground: () -> Boolean = { false },
) {
    // The real entry point, which Hilt calls. The primary constructor takes
    // the sign-in state as a plain type, so LiveActivityManagerTest and
    // LiveActivityManagerRestartTest can build the real manager without
    // AuthService's dependency graph. Same split as LiveActivityPreferences
    // and NotificationSettingsSync.
    @Inject constructor(
        preferences: LiveActivityPreferences,
        notifier: LiveActivityNotifier,
        dataCache: DataCache,
        authService: AuthService,
        appPrefs: AppPreferences,
        academicCalendar: org.ntust.app.tigerduck.academic.AcademicCalendarStore,
        boundaryScheduler: LiveActivityBoundaryScheduler,
        @ApplicationScope appScope: CoroutineScope,
        courseChangeStore: CourseChangeStore,
        sessions: AccountSessions,
        wakeMonitor: LiveUpdateWakeMonitor,
        systemPermissions: SystemPermissions,
    ) : this(
        preferences = preferences,
        notifier = notifier,
        dataCache = dataCache,
        // authState, not a session-liveness check; see refreshLocked.
        isSignedIn = { authService.authState.value },
        appPrefs = appPrefs,
        academicCalendar = academicCalendar,
        boundaryScheduler = boundaryScheduler,
        appScope = appScope,
        courseChanges = courseChangeStore::current,
        // Cold, so the store reads its copy from disk once this is collected
        // on the app's scope, not as the manager is injected on the main thread.
        courseChangesUpdated = flow { emitAll(courseChangeStore.changes) },
        session = sessions.school,
        wakeMonitor = wakeMonitor,
        heldBackInBackground = systemPermissions::liveUpdatesBlockedByBackground,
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
            // new course changes feed: a class it cancels, moves or puts in
            // another room changes the Live Update and its boundaries.
            merge(
                preferences.changeEvent,
                dataCache.assignmentMarksVersion.drop(1),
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
     * Takes the Live Update and its alarms down at sign-out. The manager
     * itself stays up: it used to stop for the rest of the process, so after
     * signing in again only a restart brought the Live Update back. A refresh
     * still running takes down what it armed as it ends.
     */
    fun stop() {
        wakeMonitor.setActive(false)
        boundaryScheduler.cancel()
        notifier.cancel()
        refresh()
    }

    /**
     * Re-arms a fallback wake-up alarm after a boundary refresh fails or times
     * out, so one transient error does not leave the alarm chain dead. An
     * alarm of its own, so a boundary armed sooner still fires on time; see
     * [LiveActivityBoundaryScheduler.scheduleRetryAt].
     */
    internal fun scheduleRetryAfterFailure() {
        if (!preferences.isEnabled || !isSignedIn() || !session.current.isCurrent) return
        boundaryScheduler.scheduleRetryAt(AppClock.nowMillis() + LIVE_UPDATE_RETRY_DELAY_MS)
    }

    private suspend fun refreshInternal(quiet: Boolean = false, afterWake: Boolean = false) = refreshLock.withLock {
        // Before the state: a sign-out in between ends what this refresh would post.
        val signIn = session.current
        try {
            // A retry left by an earlier failure goes once the Live Update and its boundary are back.
            if (refreshLocked(signIn, quiet, afterWake)) boundaryScheduler.cancelRetry() else scheduleRetryAfterFailure()
        } finally {
            // What it armed past the sign-out's stop. The next sign-in's refresh waits for this lock.
            if (!signIn.isCurrent) {
                wakeMonitor.setActive(false)
                boundaryScheduler.cancel()
            }
        }
    }

    /**
     * Whether the Live Update is as the settings want it: posted with its next boundary armed, or
     * taken down. False only when the sign-in ended before the post, which leaves no retry.
     */
    private suspend fun refreshLocked(signIn: SignIn, quiet: Boolean, afterWake: Boolean): Boolean {
        // authState, not a session-liveness check: everything below reads local JSON and the
        // academic calendar, so what matters is whether a user is signed in at all. The cookie
        // jar is in-memory: gating on it stopped the Live Update after every reboot or kill.
        val signedIn = isSignedIn()
        // Classes do not meet on a school holiday, nor before 開學 — 選課 fills the timetable
        // weeks ahead of the term, so having courses is not evidence that classes have started.
        // The chip should not surface one on such a day. Read once, so the courses and the
        // boundaries below see the same calendar.
        val calendar = academicCalendar.current()
        val optedIn = academicCalendar.optedInHolidayIds
        // 翹課 parked — see DataCache's skipped-dates section. Not read, so
        // pre-v2.0.1 marks can't suppress a class the user can no longer unskip.
        val skipped = emptyMap<String, List<String>>()
        // val skipped = dataCache.loadSkippedDates()

        // Held back in the background on vivo or OPPO, its alarms would be deleted or late and
        // the Live Update would stop where it stood; its settings page says why it is off.
        if (!preferences.isEnabled || !signedIn || heldBackInBackground()) {
            // The other silent way to get no Live Update. Signing out stops it
            // just as completely as the feature toggle, and neither says so
            // anywhere.
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "no live update: enabled=${preferences.isEnabled} signedIn=$signedIn heldBack=${heldBackInBackground()}")
            }
            wakeMonitor.setActive(false)
            notifier.cancel()
            // With no Live Update to follow, nothing needs waking for.
            boundaryScheduler.cancel()
            return true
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
        return true
    }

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
        // And 開學 and 結業, which change what today shows, with nothing to
        // announce them.
        boundaryScheduler.scheduleAt(boundaryTriggerAt(now.time, candidates, termFlips))
    }

    private companion object {
        private const val TAG = "LiveActivity"
    }
}
