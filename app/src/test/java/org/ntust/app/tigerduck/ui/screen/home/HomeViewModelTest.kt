package org.ntust.app.tigerduck.ui.screen.home

import android.app.Application
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.academic.AcademicCalendarStore
import org.ntust.app.tigerduck.academic.SemesterTerm
import org.ntust.app.tigerduck.academic.AcademicCalendar
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.auth.AuthTokenManager
import org.ntust.app.tigerduck.auth.session.AccountSession
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.auth.SignedInState
import org.ntust.app.tigerduck.auth.session.Account
import org.ntust.app.tigerduck.auth.session.AccountEvent
import org.ntust.app.tigerduck.auth.session.SignOutReason
import org.ntust.app.tigerduck.data.CourseColorStore
import org.ntust.app.tigerduck.data.CourseIgnores
import org.ntust.app.tigerduck.data.CourseIgnoreEffects
import org.ntust.app.tigerduck.data.CourseIgnoreSync
import org.ntust.app.tigerduck.data.CourseIgnoreWriter
import org.ntust.app.tigerduck.data.MarkWriter
import org.ntust.app.tigerduck.data.TOOK
import org.ntust.app.tigerduck.data.UnsentMarks
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.CredentialManager
import org.ntust.app.tigerduck.liveactivity.LiveActivityBoundaryScheduler
import org.ntust.app.tigerduck.liveactivity.LiveActivityManager
import org.ntust.app.tigerduck.liveactivity.LiveActivityNotifier
import org.ntust.app.tigerduck.display.DisplayChoices
import org.ntust.app.tigerduck.display.DisplayEdits
import org.ntust.app.tigerduck.display.HomeLayoutSyncer
import org.ntust.app.tigerduck.display.ScheduleDisplaySyncer
import org.ntust.app.tigerduck.liveactivity.LiveActivityPreferences
import org.ntust.app.tigerduck.network.CourseService
import org.ntust.app.tigerduck.network.EarlyAssignments
import org.ntust.app.tigerduck.network.MoodleService
import org.ntust.app.tigerduck.network.NetworkChecker
import org.ntust.app.tigerduck.network.OfflineRetry
import org.ntust.app.tigerduck.network.networkChecker
import org.ntust.app.tigerduck.notification.AssignmentNotificationScheduler
import org.ntust.app.tigerduck.notification.NotificationChannelRegistrar
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.push.BackendSyncResult
import org.ntust.app.tigerduck.push.WriteAnswer
import org.ntust.app.tigerduck.review.ReviewPrompt
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.sync.PassSteps
import org.ntust.app.tigerduck.sync.SchoolUploads
import org.ntust.app.tigerduck.sync.SyncPass
import org.ntust.app.tigerduck.sync.Synchronizer
import org.ntust.app.tigerduck.sync.reconcile.Reconciler
import org.ntust.app.tigerduck.ui.component.AssignmentRowState
import org.ntust.app.tigerduck.ui.component.NetworkWait
import org.ntust.app.tigerduck.data.model.AssignmentFilter
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.shared.clock.ClockOverride
import java.time.LocalDateTime
import java.time.LocalDate
import java.util.Date
import org.ntust.app.tigerduck.AppConstants
import org.ntust.app.tigerduck.util.bare
import org.ntust.app.tigerduck.util.set
import org.ntust.app.tigerduck.util.SharedFetch
import org.ntust.app.tigerduck.util.testSignIn
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.annotation.Config

/**
 * Home as a signed-in student leaves it, with the real cache and preferences and no network.
 * Only what Home reads on the way is real: the other collaborators are bare instances, so a
 * test that makes Home reach one fails loudly.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class HomeViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private lateinit var cache: DataCache
    private lateinit var home: HomeViewModel
    private lateinit var prefs: AppPreferences
    private lateinit var calendar: AcademicCalendarStore

    /** Builds a Home as setUp does: a second one is a cold start, from the preferences as they are. */
    private lateinit var build: () -> HomeViewModel
    private val series = SignInSeries()
    private val signedIn = SignedInState(true)
    private val session = AccountSession(series, CoroutineScope(SupervisorJob())).also { it.signedInFrom(signedIn.signedIn) }

    /** Settings' course color changes, such as its reset, which Home reads the courses again on. */
    private val colorChanges = MutableSharedFlow<Unit>()

    /** What the other screens tell Home of: an edit, or a full sync asked for. */
    private val localEdits = LocalEdits()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        val context = RuntimeEnvironment.getApplication()
        prefs = AppPreferences(context)
        calendar = AcademicCalendarStore(context, OkHttpClient(), prefs)
        cache = DataCache(context, calendar)
        val credentials = CredentialManager(context.getSharedPreferences("credentials-test", 0))
        credentials.ntustStudentId = "B00015999"
        val auth = bare<AuthService>().also {
            it.set("signedInState", signedIn)
            it.set("authState", signedIn.signedIn)
            it.set("credentials", credentials)
        }
        val colors = bare<CourseColorStore>().also { it.set("changeEvent", colorChanges) }
        val courses = bare<CourseService>().also { it.set("academicCalendar", calendar) }
        val tokens = bare<AuthTokenManager>().also { it.set("session", session) }
        build = {
            HomeViewModel(
                bare(), auth, cache, courses, bare(), AssignmentNotificationScheduler(context), prefs, colors, bare(),
                liveActivity(context, prefs, calendar), bare(), bare(),
                bare(), bare(), tokens, bare(), unsentMarks, localEdits, bare(), bare(), bare(), bare(), bare(), display,
            )
        }
        home = build()
    }

    /** The real stores of Home's layout, with nothing sent: TigerSync is off. */
    private val display by lazy {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher())
        val choices = DisplayChoices(prefs, RuntimeEnvironment.getApplication().getSharedPreferences("tigerduck_prefs", 0), { null })
        DisplayEdits(
            choices, ScheduleDisplaySyncer({ error("TigerSync is off") }, choices, { false }, scope),
            HomeLayoutSyncer({ error("TigerSync is off") }, choices, { false }, scope), scope,
        )
    }

    /** Whether the Assignments sync is on: off, a tap stays on this phone and nothing leaves for a backend. */
    private var marksSync = false

    /** The marks sent to the backend while [marksSync] is on, by assignment id. */
    private val marksSent = mutableListOf<Pair<Int, String>>()

    private val unsentMarks by lazy {
        UnsentMarks(
            cache,
            MarkWriter { id, status, _, _, _ -> marksSent += id to status; TOOK },
            records = { marksSync },
            sends = { marksSync },
        )
    }

    /**
     * The real manager, whose refresh is queued on a scope nothing runs: a refresh is Home's
     * business only as far as it is asked for.
     */
    private fun liveActivity(context: Application, prefs: AppPreferences, calendar: AcademicCalendarStore): LiveActivityManager {
        val liveUpdate = LiveActivityPreferences(context)
        return LiveActivityManager(
            preferences = liveUpdate,
            notifier = LiveActivityNotifier(context, liveUpdate, prefs, NotificationChannelRegistrar(context, prefs)),
            dataCache = cache,
            isSignedIn = { true },
            appPrefs = prefs,
            academicCalendar = calendar,
            boundaryScheduler = LiveActivityBoundaryScheduler(context),
            appScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher()),
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `a TalkBack move is made on the layout as it is and saved at once`() {
        val ids = home.sections.value.map { it.id }
        assertTrue("the default layout has a section to move past", ids.size >= 2)

        val landed = home.step { HomeSectionLayout.stepSection(it, ids[0], by = 1, shown = ids) }

        val moved = listOf(ids[1], ids[0]) + ids.drop(2)
        assertEquals(2 to ids.size, landed?.let { it.position to it.count })
        assertEquals(moved, home.sections.value.map { it.id })
        assertEquals(moved, prefs.homeSections.map { it.id })
        // A step that moves nothing answers so, and leaves the layout as it was.
        assertEquals(null, home.step { HomeSectionLayout.stepSection(it, ids[0], by = -1, shown = listOf(ids[0])) })
        assertEquals(moved, prefs.homeSections.map { it.id })
    }

    @Test
    fun `a layout another device made shows at once, and an edit here starts from it`() {
        prefs.homeSections = prefs.homeSections.reversed()
        assertEquals(prefs.homeSections.map { it.id }, home.sections.value.map { it.id })

        home.removeSection(home.sections.value.first().id)
        assertEquals(listOf("today-courses"), prefs.homeSections.map { it.id })
    }

    @Test
    fun `a course added in the class table reaches Home without a sync`() = runTest {
        try {
            dispatcher.scheduler.runCurrent()

            // What the class table does for an add: its edit is saved, with no sync round after it.
            cache.saveCourses(listOf(Course(courseNo = "CS1001", courseName = "Added in the class table")), testSignIn())

            assertEquals(listOf("CS1001"), homeCourseNos())
        } finally {
            // Home's clock ticker never ends, and runTest waits for every coroutine on its scheduler.
            home.viewModelScope.cancel()
        }
    }

    /**
     * A tap saves its own assignment's mark onto the marks as stored, never Home's whole sets: a
     * pull's mark of another assignment, saved where Home has not read it yet (the background's,
     * or Home's own before it shows it), stays.
     */
    @Test
    fun `a tap saves only its own assignment, so a pull's mark Home has not read yet stays`() = runTest {
        try {
            dispatcher.scheduler.runCurrent()
            prefs.notifyAssignments = false
            cache.saveIgnoredAssignments(setOf("7"), testSignIn())

            home.toggleIgnore(assignment("8", taipei("12:00:00")))
            repeat(400) {
                dispatcher.scheduler.runCurrent()
                if (cache.loadIgnoredAssignments().size == 2) return@repeat
                Thread.sleep(5)
            }

            assertEquals("beside the pull's mark of another assignment", setOf("7", "8"), cache.loadIgnoredAssignments())
        } finally {
            home.viewModelScope.cancel()
        }
    }

    @Test
    fun `a sign-out and a sign-in landing before it runs are both seen`() = runTest {
        try {
            dispatcher.scheduler.runCurrent()
            // What the student who left has on the page.
            home.ignoredAssignmentIds.let { (it as MutableStateFlow<Set<String>>).value = setOf("7") }
            // The page stops as it clears: the sign-in's load reaches what this test leaves bare.
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                home.ignoredAssignmentIds.first { it.isEmpty() }
                home.viewModelScope.cancel()
            }

            signedIn.set(false) { session.emit(AccountEvent.SignedOut(Account.SCHOOL, SignOutReason.SCHOOL, series.current, null)) }
            signedIn.set(true) { session.emit(AccountEvent.SignedIn(Account.SCHOOL, byHand = false)) }
            dispatcher.scheduler.runCurrent()

            assertEquals(emptySet<String>(), home.ignoredAssignmentIds.value)
        } finally {
            home.viewModelScope.cancel()
        }
    }

    @Test
    fun `a sign-in that ended before Home's reload shows nothing of the files`() = runTest {
        try {
            dispatcher.scheduler.runCurrent()
            series.end()

            // The class table's save, then a round's end: neither may reach Home under an ended sign-in.
            cache.saveCourses(listOf(Course(courseNo = "CS1001", courseName = "The account's that left")), testSignIn())
            cache.notifyBackgroundSyncComplete()

            assertEquals(emptyList<String>(), homeCourseNos())
        } finally {
            home.viewModelScope.cancel()
        }
    }

    @Test
    fun `a color change after the sign-in ended shows nothing of the files`() = runTest {
        try {
            dispatcher.scheduler.runCurrent()
            series.end()
            // The departing account's courses, which the sign-out's late wipe has yet to take.
            cache.saveCourses(listOf(Course(courseNo = "CS1001", courseName = "The account's that left")), testSignIn())

            colorChanges.emit(Unit)

            assertEquals(emptyList<String>(), homeCourseNos())
        } finally {
            home.viewModelScope.cancel()
        }
    }

    @Test
    fun `a courses save does not drop a mark Home holds that disk does not yet`() = runTest {
        try {
            dispatcher.scheduler.runCurrent()
            // A swipe still on its way to disk: Home holds the id, the file does not.
            home.ignoredAssignmentIds.let { (it as MutableStateFlow<Set<String>>).value = setOf("7") }

            cache.saveCourses(listOf(Course(courseNo = "CS1001", courseName = "Added in the class table")), testSignIn())
            assertEquals(listOf("CS1001"), homeCourseNos())

            assertEquals(setOf("7"), home.ignoredAssignmentIds.value)
        } finally {
            home.viewModelScope.cancel()
        }
    }

    @Test
    fun `a courses save leaves the assignment reminders armed`() = runTest {
        try {
            dispatcher.scheduler.runCurrent()
            // The scheduler's own record of what it armed: re-arming rewrites it.
            val tracker = RuntimeEnvironment.getApplication().getSharedPreferences("notification_tracker", 0)
            tracker.edit().putStringSet("scheduled_ids", setOf("armed")).commit()

            cache.saveCourses(listOf(Course(courseNo = "CS1001", courseName = "Added in the class table")), testSignIn())
            assertEquals(listOf("CS1001"), homeCourseNos())

            assertEquals(setOf("armed"), tracker.getStringSet("scheduled_ids", null))
        } finally {
            home.viewModelScope.cancel()
        }
    }

    /**
     * Home's quiet sync, on a return or a poll, has its pull out when a school sign-out ends the
     * sign-in. The departing account's files stay on disk until the sign-out's late wipe, and Home
     * has already emptied its lists: the pull's answer must neither show those files again nor
     * arm their assignments' reminders, which the sign-out cancelled.
     */
    @Test
    fun `a quiet sync whose sign-in ended while its pull was out shows nothing and arms nothing`() = runTest {
        try {
            dispatcher.scheduler.runCurrent()
            AppClock.setOverride(ClockOverride(taipei("09:00:00"), frozen = true, savedAtRealMillis = 0L))
            prefs.notifyAssignments = true
            // The departing account's files, which the late wipe has yet to take.
            cache.saveCourses(listOf(Course(courseNo = "CS1001", courseName = "The account's that left")), testSignIn())
            cache.saveAssignments(listOf(assignment("7", taipei("21:00:00"))), testSignIn())
            val pull = HeldPull()
            home.set("networkChecker", online())
            home.set("backendSync", pull.backendSync())
            home.set("hasLoaded", true)

            val before = home.viewModelScope.coroutineContext.job.children.toSet()
            home.syncOnForeground()
            val sync = (home.viewModelScope.coroutineContext.job.children.toSet() - before).single()
            dispatcher.scheduler.runCurrent()
            assertTrue("the pull is out", pull.out.isCompleted)

            series.end()
            signedIn.set(false) { session.emit(AccountEvent.SignedOut(Account.SCHOOL, SignOutReason.SCHOOL, series.current, null)) }
            dispatcher.scheduler.runCurrent()
            pull.held.complete(Unit)
            runUntil { sync.isCompleted }

            assertEquals(emptyList<Course>(), home.allCourses.value)
            val tracker = RuntimeEnvironment.getApplication().getSharedPreferences("notification_tracker", 0)
            assertEquals(null, tracker.getStringSet("scheduled_ids", null))
        } finally {
            AppClock.setOverride(null)
            home.viewModelScope.cancel()
        }
    }

    /**
     * Course sync back on (`ReenableCheck`): the backend may have no course of this phone's until
     * Home's sync uploads them, and what waited for their rows goes right after it.
     */
    @Test
    fun `a full sync asked for from another screen starts at once, one just made or not`() = runTest {
        try {
            dispatcher.scheduler.runCurrent()
            val pull = HeldPull()
            home.set("networkChecker", online())
            home.set("backendSync", pull.backendSync())
            cache.saveAssignments(listOf(assignment("7", taipei("21:00:00"))), testSignIn())
            val uploaded = mutableListOf<List<String>>()
            home.set("schoolUploads", SchoolUploads(null, home.viewModelScope, cache) { sent, _ -> uploaded += sent.map { it.assignmentId } })
            home.set("lastBackendPullMs", System.currentTimeMillis())

            localEdits.askFullSync()
            dispatcher.scheduler.runCurrent()

            assertTrue("the pull is out", pull.out.isCompleted)
            assertEquals("not before the sync is done", 0, pull.drains)
            assertEquals(emptyList<List<String>>(), uploaded)
            pull.held.complete(Unit)
            runUntil { pull.drains == 1 }
            // The assignments too, which the marks waiting go after.
            runUntil { uploaded == listOf(listOf("7")) }
        } finally {
            home.viewModelScope.cancel()
        }
    }

    /**
     * Moodle reports an assignment submitted that still holds a mark of its own: as iOS's
     * AssignmentMarks, Home leaves the mark as stored, here, on disk and on the backend, and only
     * stops it showing (tigerduck-app-android#930).
     */
    @Test
    fun `a submission leaves the assignment's own mark as stored, and sends nothing`() = runTest {
        try {
            dispatcher.scheduler.runCurrent()
            marksSync = true
            prefs.notifyAssignments = false
            cache.saveIgnoredAssignments(setOf("7", "9"), testSignIn())
            val submitted = { id: String -> assignment(id, taipei("12:00:00")).copy(isCompleted = true) }
            cache.saveAssignments(listOf(submitted("7"), submitted("8"), assignment("9", taipei("12:00:00"))), testSignIn())

            cache.notifyBackgroundSyncComplete()
            repeat(400) {
                dispatcher.scheduler.runCurrent()
                if (shownAssignmentIds().size == 3) return@repeat
                Thread.sleep(5)
            }
            assertEquals("Home read the assignments", setOf("7", "8", "9"), shownAssignmentIds())
            // Time for a clearing to land, were there one.
            repeat(60) {
                dispatcher.scheduler.runCurrent()
                Thread.sleep(5)
            }

            assertEquals(setOf("7", "9"), home.ignoredAssignmentIds.value)
            assertEquals(setOf("7", "9"), cache.loadIgnoredAssignments())
            assertEquals(emptyList<Pair<Int, String>>(), marksSent)
        } finally {
            home.viewModelScope.cancel()
        }
    }

    /** A submitted assignment takes no mark of its own, even from a row drawn before Moodle saw it. */
    @Test
    fun `a submitted assignment is not ignored`() = runTest {
        try {
            dispatcher.scheduler.runCurrent()
            prefs.notifyAssignments = false
            val open = assignment("7", taipei("12:00:00"))
            showAssignments(open.copy(isCompleted = true))

            home.toggleIgnore(open)
            dispatcher.scheduler.runCurrent()

            assertEquals(emptySet<String>(), home.ignoredAssignmentIds.value)
        } finally {
            home.viewModelScope.cancel()
        }
    }

    /**
     * Greptile on #933: a read of the cache that lands after a course tap from a row's menu, before
     * the tap's own write, must not take the tap back; and a second tap then stops ignoring the
     * course, rather than ignoring it again.
     */
    @Test
    fun `a cache read before a course tap's write does not take the tap back, and a second tap undoes it`() = runTest {
        try {
            dispatcher.scheduler.runCurrent()
            prefs.notifyAssignments = false
            val sent = mutableListOf<Boolean?>()
            val sync = CourseIgnoreSync(
                dataCache = cache,
                writer = CourseIgnoreWriter { _, ignore, _, _, _, _ ->
                    sent += ignore
                    WriteAnswer(sent = true, serverClockUs = null, applied = null, values = mapOf("ignore_assignments" to ignore))
                },
                effects = CourseIgnoreEffects {},
                sends = { true },
                clock = { 1_000L },
            )
            // The lock every write of the ignored courses takes: held, the taps' writes wait on it.
            val writesHeld = sync.javaClass.getDeclaredField("mutex").apply { isAccessible = true }.get(sync) as Mutex
            writesHeld.lock()
            home.set("courseIgnores", HomeCourseIgnores(sync, LocalEdits(), CoroutineScope(dispatcher)))
            val homework = assignment("7", taipei("12:00:00"))
            showAssignments(homework)

            home.toggleIgnoreCourse(homework)
            dispatcher.scheduler.runCurrent()
            assertEquals("the tap shows at once", setOf("7"), courseIgnoredIds())
            // Another write of the marks lands, and Home reads the ignored courses again before
            // the tap's own write: the file has no course ignored yet.
            cache.saveIgnoredAssignments(setOf("9"), testSignIn())
            repeat(60) {
                dispatcher.scheduler.runCurrent()
                Thread.sleep(5)
            }
            assertEquals("the read took the tap back", setOf("7"), courseIgnoredIds())

            home.toggleIgnoreCourse(homework)
            writesHeld.unlock()
            repeat(400) {
                dispatcher.scheduler.runCurrent()
                if (sent.lastOrNull() == false && courseIgnoredIds().isEmpty()) return@repeat
                Thread.sleep(5)
            }

            assertEquals("the second tap stops ignoring the course", false, sent.lastOrNull())
            assertEquals(emptySet<String>(), cache.loadIgnoredCourses())
            assertEquals(emptySet<String>(), courseIgnoredIds())
        } finally {
            home.viewModelScope.cancel()
        }
    }

    /**
     * Offline, a refresh waits for the network before it says there is none (#882), and Home
     * refreshes all that while, as the calendar and the score page do: its dot spins, and its pull
     * is marked as refreshing (HomeRefreshWiringTest), so a second pull hurries the wait rather than
     * vibrate at its threshold and fill its ring with no "refreshing" line; TigerPullToRefresh does
     * that, never calling refresh() while refreshing. A second ask that does reach Home, such as a
     * language rerun, joins the wait. It ends with the wait, which says no network once.
     */
    @Test
    fun `a refresh waiting for the network refreshes until the wait ends, and a second ask joins it`() = runTest {
        try {
            offline()
            val saidOffline = mutableListOf<Unit>()
            home.viewModelScope.launch { home.noNetworkEvent.collect { saidOffline += it } }
            dispatcher.scheduler.runCurrent()

            home.refresh()
            dispatcher.scheduler.runCurrent()
            assertTrue("not refreshing while it waits for the network", home.isRefreshing.value)

            dispatcher.scheduler.advanceTimeBy(4_000) // past its first two waits, of 1 s and 3 s
            home.refresh()
            dispatcher.scheduler.advanceTimeBy(4_999) // its last wait, of 5 s, but for a millisecond
            dispatcher.scheduler.runCurrent()
            assertTrue("stopped refreshing before the wait ended", home.isRefreshing.value)
            assertEquals(emptyList<Unit>(), saidOffline)

            dispatcher.scheduler.advanceTimeBy(1)
            dispatcher.scheduler.runCurrent()
            assertFalse("still refreshing after the wait", home.isRefreshing.value)
            assertEquals("said no network once, for both asks", 1, saidOffline.size)
        } finally {
            home.viewModelScope.cancel()
        }
    }

    /** A page resumes as it first shows, ahead of load(), whose own fetch pulls (tigerduck-app#1319). */
    @Test
    fun `the resume that comes with a launch starts no sync of its own`() = runTest {
        try {
            dispatcher.scheduler.runCurrent()
            home.set("networkChecker", online())
            val before = home.viewModelScope.coroutineContext.job.children.toSet()

            home.syncOnForeground()

            assertEquals(before, home.viewModelScope.coroutineContext.job.children.toSet())
        } finally {
            home.viewModelScope.cancel()
        }
    }

    /** The return's fetch pulls from the backend itself, once its probe answers: the ON_RESUME after it starts no sync beside it. */
    @Test
    fun `a return whose network is still being asked about starts one backend sync`() = runTest {
        try {
            dispatcher.scheduler.runCurrent()
            val probe = CompletableDeferred<Boolean>()
            home.set("offlineRetry", OfflineRetry({ probe.await() }, emptyFlow(), home.viewModelScope) {})
            home.set("hasLoaded", true)
            home.javaClass.getDeclaredMethod("fetchOnReturn").apply { isAccessible = true }.invoke(home)
            dispatcher.scheduler.runCurrent()
            val asked = home.viewModelScope.coroutineContext.job.children.toSet()

            home.syncOnForeground()

            assertEquals(asked, home.viewModelScope.coroutineContext.job.children.toSet())
        } finally {
            home.viewModelScope.cancel()
        }
    }

    /**
     * Home with no network, whose pull reaches only what it asks before the wait: the shared answers
     * it expires, and the rating ask a failed load withdraws.
     */
    private fun offline() {
        home.set("networkWait", NetworkWait({ dispatcher.scheduler.currentTime }) { false })
        val idle = CoroutineScope(Job().apply { cancel() })
        fun shared() = SharedFetch<String, Unit>(idle, 0L) { 0L }
        val moodle = bare<MoodleService>()
        moodle.set("sharedEnrolled", shared())
        moodle.set("sharedAssignments", shared())
        moodle.set("earlyAssignments", EarlyAssignments(idle, 0L, { 0L }) { _, _ -> emptyList() })
        home.set("moodleService", moodle)
        HomeViewModel::class.java.getDeclaredField("courseService").apply { isAccessible = true }.get(home)!!.set("sharedCourseNos", shared())
        home.set("reviewPrompt", bare<ReviewPrompt>().also { it.set("_pending", MutableStateFlow(false)) })
    }

    /** A network NetworkChecker takes for one: the default network, with the internet and validated. */
    private fun online(): NetworkChecker {
        val context = RuntimeEnvironment.getApplication()
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val capabilities = ShadowNetworkCapabilities.newInstance()
        shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        shadowOf(connectivity).setNetworkCapabilities(connectivity.activeNetwork, capabilities)
        return networkChecker(context).also { assertTrue("online", it.isAvailable()) }
    }

    /**
     * Home's pull, through the real [Synchronizer], held out until [held] completes: [out] says it
     * is out. It then answers that no sync ran, as a pull with TigerSync off does.
     */
    private class HeldPull {
        val out = CompletableDeferred<Unit>()
        val held = CompletableDeferred<Unit>()

        /** Each drain of the outbox: none is this pull's, which answers that it did not run. */
        var drains = 0

        private val steps = object : PassSteps {
            override suspend fun mayRun(): Boolean {
                out.complete(Unit)
                held.await()
                return false
            }
            override fun beginCourseSync() = error("not reached")
            override fun endCourseSync(courseSync: DataCache.CourseSync) = error("not reached")
            override suspend fun stampDeletes() = error("not reached")
            override suspend fun fetch(signIn: SignIn, courseSync: DataCache.CourseSync) = error("not reached")
            override suspend fun listed(result: BackendSyncResult, signIn: SignIn) = error("not reached")
            override fun policy() = error("not reached")
            override fun recordTaken(pass: SyncPass, took: Set<String>) = error("not reached")
            override fun noteRevision(pass: SyncPass) = error("not reached")
            override fun notePull(pass: SyncPass) = error("not reached")
            override fun synced() = error("not reached")
            override fun afterSync(pass: SyncPass): suspend () -> Boolean = error("not reached")
            override fun failed() = error("not reached")
        }

        private val none = object : Reconciler {
            override suspend fun reconcile(pass: SyncPass) = true
        }

        fun backendSync(): HomeBackendSync = bare<HomeBackendSync>().also {
            it.set(
                "synchronizer",
                Synchronizer(
                    drain = { drains++ }, foreground = steps, background = steps,
                    marks = none, ignores = none, overrides = none, holidays = none, roster = none,
                ),
            )
        }
    }

    /** Runs Home's coroutines until [done], giving the cache's IO reads their time. */
    private fun runUntil(done: () -> Boolean) {
        repeat(200) {
            dispatcher.scheduler.runCurrent()
            if (done()) return
            Thread.sleep(10)
        }
        throw AssertionError("Home did not finish in time")
    }

    /**
     * A Taipei wall time on a made-up day, as epoch millis. No test reads the real date: the
     * clock is set to these.
     */
    private fun taipei(time: String): Long =
        LocalDateTime.parse("2026-11-05T$time").atZone(AppConstants.TAIPEI_ZONE).toInstant().toEpochMilli()

    private fun assignment(id: String, due: Long) = Assignment(
        assignmentId = id, courseNo = "CS1001", courseName = "Fake course", title = id, dueDate = Date(due),
    )

    @Suppress("UNCHECKED_CAST")
    private fun showAssignments(vararg assignments: Assignment) {
        val all = home.javaClass.getDeclaredField("_allAssignments")
            .apply { isAccessible = true }.get(home) as MutableStateFlow<List<Assignment>>
        all.value = assignments.toList()
    }

    private fun upcomingIds(): List<String> = home.shownAssignments.value.list.map { it.assignmentId }

    /** The rows Home draws as ignored with their course. */
    private fun courseIgnoredIds(): Set<String> = home.shownAssignments.value.courseIgnoredIds

    /** Whether the 已忽略 tab has anything to show. */
    private fun hasIgnored(): Boolean = home.shownAssignments.value.hasIgnored

    @Suppress("UNCHECKED_CAST")
    private fun shownAssignmentIds(): Set<String> =
        (home.javaClass.getDeclaredField("_allAssignments").apply { isAccessible = true }.get(home) as MutableStateFlow<List<Assignment>>)
            .value.mapTo(HashSet()) { it.assignmentId }

    /** Time the phone slept: the clock moved on while the scheduler's did not. */
    private var slept = 0L

    /** Home's clock tied to the scheduler's virtual time, so a test waits by advancing it, never by sleeping. */
    private fun runClockFrom(time: String) {
        val base = taipei(time)
        slept = 0L
        home.minuteClock = { base + dispatcher.scheduler.currentTime + slept }
    }

    /** [assignment]'s row as it reads at Home's clock now, with no mark of the user's. */
    private fun rowState(assignment: Assignment) =
        AssignmentRowState.of(assignment, isIgnored = false, isCourseIgnored = false, Date(home.minuteClock()))

    /**
     * A running clock at 11:19:30. An assignment due at 11:19:55 sits first in 全部 while it is
     * still ahead, and moves behind the later one the moment it falls due, when its row turns past
     * due (AssignmentRowClock): not at the next whole minute, five seconds after the row.
     */
    @Test
    fun `an assignment falling due moves to the past the moment its row turns past due`() = runTest {
        try {
            runClockFrom("11:19:30")
            home.setAssignmentFilter(AssignmentFilter.ALL)
            val due = assignment("A", taipei("11:19:55"))
            showAssignments(due, assignment("B", taipei("11:30:00")))
            dispatcher.scheduler.runCurrent()
            assertEquals(listOf("A", "B"), upcomingIds())

            // 11:19:55.000, its due time itself: still ahead, as its row still is.
            dispatcher.scheduler.advanceTimeBy(25_000)
            dispatcher.scheduler.runCurrent()
            assertEquals(AssignmentRowState.OPEN, rowState(due))
            assertEquals(listOf("A", "B"), upcomingIds())

            dispatcher.scheduler.advanceTimeBy(1)
            dispatcher.scheduler.runCurrent()
            assertEquals(AssignmentRowState.OVERDUE, rowState(due))
            assertEquals(listOf("B", "A"), upcomingIds())
        } finally {
            home.viewModelScope.cancel()
        }
    }

    /**
     * Within one minute, so no minute tick reads the clock: the list waits for the next due time
     * alone and reads the clock as it passes, not in between, and not on a tab whose order the
     * clock does not change.
     */
    @Test
    fun `the list wakes only as a due time passes, and only where that moves a row`() = runTest {
        try {
            runClockFrom("11:19:30")
            var reads = 0
            val clock = home.minuteClock
            home.minuteClock = { reads++; clock() }
            home.setAssignmentFilter(AssignmentFilter.ALL)
            showAssignments(
                assignment("A", taipei("11:19:40")),
                assignment("C", taipei("11:19:50")),
                assignment("B", taipei("11:30:00")),
            )
            dispatcher.scheduler.runCurrent()
            dispatcher.scheduler.advanceTimeBy(10_001) // 11:19:40.001: A has passed.
            dispatcher.scheduler.runCurrent()
            assertEquals(listOf("C", "B", "A"), upcomingIds())

            val passedA = reads
            dispatcher.scheduler.advanceTimeBy(9_000) // 11:19:49.001
            dispatcher.scheduler.runCurrent()
            assertEquals("woke between due times", passedA, reads)

            // 未完成 orders by date alone: C's due time moves nothing there, and wakes nothing.
            home.setAssignmentFilter(AssignmentFilter.INCOMPLETE)
            dispatcher.scheduler.runCurrent()
            val switched = reads
            dispatcher.scheduler.advanceTimeBy(10_000) // 11:19:59.001
            dispatcher.scheduler.runCurrent()
            assertEquals(listOf("A", "C", "B"), upcomingIds())
            assertEquals("woke on a tab the clock does not order", switched, reads)
        } finally {
            home.viewModelScope.cancel()
        }
    }

    /** A frozen debug clock moves only when it is set again: the list waits for no due time on it. */
    @Test
    fun `a frozen debug clock wakes nothing, a due time ahead or not`() = runTest {
        try {
            AppClock.setOverride(ClockOverride(taipei("11:19:54"), frozen = true, savedAtRealMillis = 0L))
            var reads = 0
            home.minuteClock = { reads++; AppClock.nowMillis() }
            home.setAssignmentFilter(AssignmentFilter.ALL)
            showAssignments(assignment("A", taipei("11:19:55")), assignment("B", taipei("11:30:00")))
            dispatcher.scheduler.runCurrent()
            val seen = reads

            dispatcher.scheduler.advanceTimeBy(10 * 60_000L)
            dispatcher.scheduler.runCurrent()

            assertEquals(seen, reads)
            assertEquals(listOf("A", "B"), upcomingIds())
        } finally {
            AppClock.setOverride(null)
            home.viewModelScope.cancel()
        }
    }

    /**
     * An assignment Moodle names no term for is ignored with its course in the current term. The term
     * moves on while Home stays open, here as the calendar publishes the next one, and nothing Home
     * lists changes: the next minute's ordering asks again which term it is. The assignment shows,
     * its row no longer looks ignored with its course, and the 已忽略 tab has nothing left, all at
     * that one ordering, so the list, the row and the tab agree.
     */
    @Test
    fun `a course's ignore is read in the term at each ordering, not only when the list changes`() = runTest {
        try {
            runClockFrom("11:19:30")
            val first = SemesterTerm("1141", LocalDate.of(2000, 9, 1), LocalDate.of(2001, 1, 31))
            publishTerms(first)
            ignoreCourse(CourseIgnores.key("1141", "CS1001"))
            home.setAssignmentFilter(AssignmentFilter.INCOMPLETE)
            showAssignments(assignment("A", taipei("12:00:00")))
            dispatcher.scheduler.runCurrent()
            assertEquals(emptyList<String>(), upcomingIds())
            assertEquals(setOf("A"), courseIgnoredIds())
            assertTrue("the 已忽略 tab has the course's assignment", hasIgnored())
            assertTrue("the 已忽略 tab not drawn while it has the course's assignment", home.shownAssignments.value.ignoredTabShown)

            publishTerms(first, SemesterTerm("1142", LocalDate.of(2001, 2, 1), LocalDate.of(2001, 6, 30)))
            dispatcher.scheduler.advanceTimeBy(30_000) // 11:20:00, the next minute
            dispatcher.scheduler.runCurrent()

            assertEquals(listOf("A"), upcomingIds())
            assertEquals("the row still looks ignored with its course", emptySet<String>(), courseIgnoredIds())
            assertFalse("the 已忽略 tab still has the assignment", hasIgnored())
            assertFalse("the 已忽略 tab still drawn with nothing in it", home.shownAssignments.value.ignoredTabShown)
        } finally {
            home.viewModelScope.cancel()
        }
    }

    /**
     * Left on 已忽略 with only a no-term assignment ignored through its course: the pause ends the
     * tab's pin and keeps the tab, which still has it. The term changes while Home is away, and on
     * the return 已忽略 has nothing left: Home goes back to 未完成 and keeps it, rather than show no
     * tab chosen over an empty list.
     */
    @Test
    fun `back on Home after the term changed, an emptied 已忽略 falls back to 未完成`() = runTest {
        try {
            runClockFrom("11:19:30")
            val first = SemesterTerm("1141", LocalDate.of(2000, 9, 1), LocalDate.of(2001, 1, 31))
            publishTerms(first)
            ignoreCourse(CourseIgnores.key("1141", "CS1001"))
            showAssignments(assignment("A", taipei("12:00:00")))
            home.setAssignmentFilter(AssignmentFilter.IGNORED)
            dispatcher.scheduler.runCurrent()
            home.onHomePaused()
            dispatcher.scheduler.runCurrent()
            assertEquals("left on a tab that still has something", AssignmentFilter.IGNORED, home.assignmentFilter.value)

            publishTerms(first, SemesterTerm("1142", LocalDate.of(2001, 2, 1), LocalDate.of(2001, 6, 30)))
            home.realignClock() // The return's resume.
            dispatcher.scheduler.runCurrent()

            assertEquals(AssignmentFilter.INCOMPLETE, home.assignmentFilter.value)
            assertEquals(AssignmentFilter.INCOMPLETE, prefs.homeAssignmentFilter)
            assertEquals(listOf("A"), upcomingIds())
        } finally {
            home.viewModelScope.cancel()
        }
    }

    /** The same with no term in it: a pull un-ignores the last one while the user is not on the tab. */
    @Test
    fun `an emptied 已忽略 the user is not on falls back to 未完成, whatever emptied it`() = runTest {
        try {
            runClockFrom("11:19:30")
            showAssignments(assignment("A", taipei("12:00:00")))
            setIgnored("A")
            home.setAssignmentFilter(AssignmentFilter.IGNORED)
            dispatcher.scheduler.runCurrent()
            home.onHomePaused()
            dispatcher.scheduler.runCurrent()
            assertEquals("left on a tab that still has something", AssignmentFilter.IGNORED, home.assignmentFilter.value)

            setIgnored()
            dispatcher.scheduler.runCurrent()

            assertEquals(AssignmentFilter.INCOMPLETE, home.assignmentFilter.value)
            assertEquals(AssignmentFilter.INCOMPLETE, prefs.homeAssignmentFilter)
        } finally {
            home.viewModelScope.cancel()
        }
    }

    /**
     * The ordering that finds a chosen 已忽略 empty and unpinned shows 未完成 itself, with its list,
     * rather than leave a frame of 已忽略's empty list, or of no tab chosen, before the fallback
     * lands. Every snapshot is caught as it is made.
     */
    @Test
    fun `the ordering that empties an unpinned 已忽略 shows 未完成 at once`() = runTest {
        val probe = CoroutineScope(Dispatchers.Unconfined)
        try {
            runClockFrom("11:19:30")
            showAssignments(assignment("A", taipei("12:00:00")))
            setIgnored("A")
            home.setAssignmentFilter(AssignmentFilter.IGNORED)
            dispatcher.scheduler.runCurrent()
            home.onHomePaused()
            dispatcher.scheduler.runCurrent()
            val seen = mutableListOf<ShownAssignments>()
            probe.launch { home.shownAssignments.drop(1).collect { seen += it } }

            setIgnored()
            dispatcher.scheduler.runCurrent()

            val emptied = seen.filter { !it.hasIgnored }
            assertTrue("no ordering found 已忽略 empty", emptied.isNotEmpty())
            assertEquals(
                emptied.map { Triple(AssignmentFilter.INCOMPLETE, listOf("A"), false) },
                emptied.map { shown -> Triple(shown.filter, shown.list.map { it.assignmentId }, shown.ignoredTabShown) },
            )
        } finally {
            probe.cancel()
            home.viewModelScope.cancel()
        }
    }

    /**
     * On 已忽略, pinned, the last one un-ignored: the tab stays, empty. Home pauses, still on screen:
     * the pin ends before the ordering that falls back lands. No frame may draw 已忽略 chosen while
     * its tab is off the screen, whatever Home draws in between. Every change of what HomeScreen
     * reads is caught as it is made.
     */
    @Test
    fun `no frame draws 已忽略 chosen while its tab is hidden, the pause included`() = runTest {
        val probe = CoroutineScope(Dispatchers.Unconfined)
        try {
            runClockFrom("11:19:30")
            showAssignments(assignment("A", taipei("12:00:00")))
            setIgnored("A")
            home.setAssignmentFilter(AssignmentFilter.IGNORED)
            dispatcher.scheduler.runCurrent()
            setIgnored()
            dispatcher.scheduler.runCurrent()
            val drawn = mutableListOf<Pair<AssignmentFilter, Boolean>>()
            probe.launch { home.shownAssignments.collect { drawn += drawnTabs() } }
            probe.launch { home.ignoredTabPinned.collect { drawn += drawnTabs() } }

            home.onHomePaused()
            dispatcher.scheduler.runCurrent()

            assertEquals(AssignmentFilter.INCOMPLETE, drawnTabs().first)
            assertEquals(emptyList<Pair<AssignmentFilter, Boolean>>(), drawn.filter { (tab, shown) -> tab == AssignmentFilter.IGNORED && !shown })
        } finally {
            probe.cancel()
            home.viewModelScope.cancel()
        }
    }

    /** The tab HomeScreen draws as chosen, and whether it draws the 已忽略 tab at all: one snapshot's. */
    private fun drawnTabs(): Pair<AssignmentFilter, Boolean> =
        home.shownAssignments.value.let { it.filter to it.ignoredTabShown }

    /**
     * A tap shows its tab, with that tab's own list, at the very next ordering, both from one
     * snapshot. D is handed in, so it is in 全部 and not in 未完成: a list left from the other tab
     * would not match.
     */
    @Test
    fun `a tap shows its tab with the next ordering`() = runTest {
        val probe = CoroutineScope(Dispatchers.Unconfined)
        try {
            runClockFrom("11:19:30")
            showAssignments(assignment("A", taipei("12:00:00")), assignment("D", taipei("13:00:00")).copy(isCompleted = true))
            home.setAssignmentFilter(AssignmentFilter.INCOMPLETE)
            dispatcher.scheduler.runCurrent()
            assertEquals(AssignmentFilter.INCOMPLETE to listOf("A"), shownTab())
            // Every snapshot as it is published, not only where each tap settles.
            val seen = mutableListOf<Pair<AssignmentFilter, List<String>>>()
            probe.launch { home.shownAssignments.collect { seen += it.filter to it.list.map(Assignment::assignmentId) } }

            home.setAssignmentFilter(AssignmentFilter.ALL)
            dispatcher.scheduler.runCurrent()
            assertEquals(AssignmentFilter.ALL to listOf("A", "D"), shownTab())

            home.setAssignmentFilter(AssignmentFilter.INCOMPLETE)
            dispatcher.scheduler.runCurrent()
            assertEquals(AssignmentFilter.INCOMPLETE to listOf("A"), shownTab())

            val lists = mapOf(AssignmentFilter.INCOMPLETE to listOf("A"), AssignmentFilter.ALL to listOf("A", "D"))
            assertEquals("a tab drawn over another's list", emptyList<Any>(), seen.filter { (tab, list) -> lists[tab] != list })
            assertTrue("no snapshot of 全部 seen", seen.any { it.first == AssignmentFilter.ALL })
        } finally {
            probe.cancel()
            home.viewModelScope.cancel()
        }
    }

    /** The tab Home draws as chosen and its list, from one snapshot. */
    private fun shownTab(): Pair<AssignmentFilter, List<String>> =
        home.shownAssignments.value.let { it.filter to it.list.map(Assignment::assignmentId) }

    /** On the tab, un-ignoring the last one keeps the tab and its filter for the visit. */
    @Test
    fun `while the user is on 已忽略, emptying it keeps the tab`() = runTest {
        try {
            runClockFrom("11:19:30")
            showAssignments(assignment("A", taipei("12:00:00")))
            setIgnored("A")
            home.setAssignmentFilter(AssignmentFilter.IGNORED)
            dispatcher.scheduler.runCurrent()

            setIgnored()
            dispatcher.scheduler.runCurrent()

            assertEquals(AssignmentFilter.IGNORED, home.assignmentFilter.value)
            assertTrue("the tab left the screen", home.ignoredTabPinned.value)
            assertEquals(AssignmentFilter.IGNORED, prefs.homeAssignmentFilter)
            // As Home draws it: 已忽略 chosen, its tab on screen, its list empty.
            val shown = home.shownAssignments.value
            assertEquals(Triple(AssignmentFilter.IGNORED, true, emptyList<Assignment>()), Triple(shown.filter, shown.ignoredTabShown, shown.list))
        } finally {
            home.viewModelScope.cancel()
        }
    }

    /**
     * A cold start on 已忽略 takes its pin from the saved tab: nothing falls back before the list
     * loads, and the tab drawn before the first ordering is that one too.
     */
    @Test
    fun `a cold start on 已忽略 keeps it while nothing has loaded`() = runTest {
        home.viewModelScope.cancel()
        prefs.homeAssignmentFilter = AssignmentFilter.IGNORED
        home = build()
        try {
            assertEquals("drawn before the first ordering", AssignmentFilter.IGNORED, home.shownAssignments.value.filter)
            assertTrue("its tab hidden before the first ordering", home.shownAssignments.value.ignoredTabShown)
            dispatcher.scheduler.runCurrent()

            assertEquals(AssignmentFilter.IGNORED, home.shownAssignments.value.filter)
            assertTrue("its tab hidden after the first, empty ordering", home.shownAssignments.value.ignoredTabShown)

            assertEquals(AssignmentFilter.IGNORED, home.assignmentFilter.value)
            assertTrue(home.ignoredTabPinned.value)
            assertEquals(AssignmentFilter.IGNORED, prefs.homeAssignmentFilter)
        } finally {
            home.viewModelScope.cancel()
        }
    }

    /** Home's own ignored ids, as a pull or a tap leaves them. */
    @Suppress("UNCHECKED_CAST")
    private fun setIgnored(vararg ids: String) {
        val ignored = home.javaClass.getDeclaredField("_ignoredAssignmentIds").apply { isAccessible = true }.get(home)
        (ignored as MutableStateFlow<Set<String>>).value = ids.toSet()
    }

    /** The academic calendar the current term is read from (CourseService), as a fetch leaves it. */
    @Suppress("UNCHECKED_CAST")
    private fun publishTerms(vararg terms: SemesterTerm) {
        val held = AcademicCalendarStore::class.java.getDeclaredField("_calendar\$delegate")
            .apply { isAccessible = true }.get(calendar) as Lazy<MutableStateFlow<AcademicCalendar>>
        held.value.value = AcademicCalendar(revision = 1, terms = terms.toList(), holidays = emptyList())
    }

    /** [key]'s course ignored, as a tap in the class table or a row's menu leaves it. */
    private fun ignoreCourse(key: String) {
        val keys = HomeViewModel::class.java.getDeclaredField("courseKeys").apply { isAccessible = true }.get(home) as HomeCourseKeys
        keys.edits.edit { it + key }
    }

    /**
     * The phone sleeps through a boundary: the wait did not count the sleep, so Home still shows
     * the old minute until the page is back in front. Then it shows the right one at once, and
     * the next boundary still redraws.
     */
    @Test
    fun `coming back to the page after sleep redraws at once and keeps the next boundary`() = runTest {
        try {
            runClockFrom("11:19:30")
            home.setAssignmentFilter(AssignmentFilter.ALL)
            showAssignments(
                assignment("A", taipei("11:19:59.500")),
                assignment("C", taipei("11:20:59.500")),
                assignment("B", taipei("11:30:00")),
            )
            dispatcher.scheduler.runCurrent()
            assertEquals(listOf("A", "C", "B"), upcomingIds())

            slept = 45_000 // 11:20:15, and no virtual time has passed
            home.realignClock()
            dispatcher.scheduler.runCurrent()
            assertEquals(listOf("C", "B", "A"), upcomingIds())

            dispatcher.scheduler.advanceTimeBy(45_000) // 11:21:00
            dispatcher.scheduler.runCurrent()
            assertEquals(listOf("B", "C", "A"), upcomingIds())

            // C's due time moved it above, so only the minute ticks are left to show the realign
            // kept them: nothing falls due before B at 11:30, yet 11:22:00 still reads the clock.
            val clock = home.minuteClock
            var reads = 0
            home.minuteClock = { reads++; clock() }
            dispatcher.scheduler.advanceTimeBy(59_999)
            dispatcher.scheduler.runCurrent()
            assertEquals("read the clock between minute boundaries", 0, reads)
            dispatcher.scheduler.advanceTimeBy(1)
            dispatcher.scheduler.runCurrent()
            assertTrue("no minute tick after the realign", reads > 0)
        } finally {
            home.viewModelScope.cancel()
        }
    }

    /** A debug clock set to a new time redraws Home at once; a frozen one needs no tick for it. */
    @Test
    fun `moving a frozen debug clock across the boundary redraws Home at once`() = runTest {
        try {
            AppClock.setOverride(ClockOverride(taipei("11:19:59"), frozen = true, savedAtRealMillis = 0L))
            home.setAssignmentFilter(AssignmentFilter.ALL)
            showAssignments(assignment("A", taipei("11:20:00")), assignment("B", taipei("11:30:00")))
            dispatcher.scheduler.runCurrent()
            assertEquals(listOf("A", "B"), upcomingIds())

            AppClock.setOverride(ClockOverride(taipei("11:20:01"), frozen = true, savedAtRealMillis = 0L))
            dispatcher.scheduler.runCurrent()

            assertEquals(listOf("B", "A"), upcomingIds())
        } finally {
            AppClock.setOverride(null)
            home.viewModelScope.cancel()
        }
    }

    /** Home's courses once its collectors have had the time the cache's IO reads take. */
    private suspend fun homeCourseNos(): List<String> {
        repeat(100) {
            dispatcher.scheduler.runCurrent()
            val nos = home.allCourses.value.map { it.courseNo }
            if (nos.isNotEmpty()) return nos
            Thread.sleep(20)
        }
        return home.allCourses.value.map { it.courseNo }
    }
}
