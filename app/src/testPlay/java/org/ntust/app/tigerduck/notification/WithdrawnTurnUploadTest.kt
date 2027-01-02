package org.ntust.app.tigerduck.notification

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.auth.AccountWorld
import org.ntust.app.tigerduck.auth.ScriptedBackend
import org.ntust.app.tigerduck.auth.accountWorld
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.ClassTableSwitch
import org.ntust.app.tigerduck.display.ScheduleDisplayDocument
import org.ntust.app.tigerduck.push.DocumentStamp
import org.ntust.app.tigerduck.push.Stamped
import org.ntust.app.tigerduck.network.ListedCourses
import org.ntust.app.tigerduck.network.model.MoodleEnrolledCourse
import org.ntust.app.tigerduck.network.resolveAnnouncementEndpoint
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.sync.DeviceClocks
import org.ntust.app.tigerduck.sync.SchoolUploads
import org.ntust.app.tigerduck.sync.V4WriteRules
import org.ntust.app.tigerduck.sync.appBackendClient
import org.ntust.app.tigerduck.sync.appSyncRig
import org.ntust.app.tigerduck.sync.oldEntryTimeAt
import org.ntust.app.tigerduck.sync.reconcile.uploadOwedWithdrawn
import org.ntust.app.tigerduck.sync.startWithdrawnTurns
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Instant
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * A turn of "Show withdrawn courses" to the upload it makes: the app's watch of the switch, the sync it
 * queues, WorkManager's run of the real [BackgroundSyncWorker], its pull, and the request as it reaches
 * the backend. The school is a stand-in, the rest the app's own. Made-up account and courses.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class WithdrawnTurnUploadTest {

    private val context = RuntimeEnvironment.getApplication()
    private val backend = ScriptedBackend(under = "/v4")
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val idleScope = CoroutineScope(Job().apply { cancel() })
    private val workThread = Executors.newSingleThreadExecutor()

    private lateinit var w: AccountWorld
    private lateinit var signIn: SignIn
    private lateinit var term: String
    private lateinit var workers: WorkerFactory

    @Volatile private var listed = ListedCourses(listOf(TAKEN), setOf(LEFT))

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(workThread).setWorkerFactory(object : WorkerFactory() {
                override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters): ListenableWorker? =
                    if (workerClassName == BackgroundSyncWorker::class.java.name) workers.createWorker(appContext, workerClassName, workerParameters) else null
            }).build(),
        )
        val prefs = AppPreferences(context)
        prefs.announcementApiBaseUrlOverride = "http://127.0.0.1:9/v4"
        // Never the real backend, even past the scripted one.
        assumeTrue(resolveAnnouncementEndpoint(prefs).overrideApplied)
        val client = appBackendClient(prefs, backend.client, V4WriteRules())
        w = accountWorld(context, context.getSharedPreferences("tigerduck_credentials", Context.MODE_PRIVATE), appScope, idleScope, backend = client)
        val rig = appSyncRig(context, w, client, DeviceClocks.WALL, appScope, idleScope, oldEntryTimeAt(context, 1_790_000_000_000L))
        runBlocking {
            assertTrue(w.auth.login("B00015998", "made-up-password"))
            w.credentials.v3Tokens.save("access-1", "refresh-1", Long.MAX_VALUE)
        }
        signIn = w.sessions.school.signIns.current
        term = w.courseService.currentSemesterCode()
        // This phone has synced its courses before: a first sync is Home's.
        w.appPrefs.school.syncedCategories.set(setOf("courses"), signIn)
        val school = object : TermCourseSync.Sources {
            override fun servesSelection(semester: String) = true
            override suspend fun selection(studentId: String, password: String, semester: String, fresh: Boolean) = listed
            override suspend fun moodle() = emptyList<MoodleEnrolledCourse>()
            override suspend fun lookUp(semester: String, courseNo: String, moodle: MoodleEnrolledCourse?, kept: Course?) = course(courseNo)
        }
        val termSync = TermCourseSync(
            w.dataCache, school,
            uploader = { courses, semester, resend, rosterTerms, signIn ->
                val _ = rig.pushApi.uploadCourses(courses, semester, signIn, resend = resend, rosterTerms = rosterTerms)
            },
            waitingAdds = rig.home.adds::waitingIn,
            uploading = { block -> rig.home.adds.uploading(block) },
            courseLocale = { "zh" },
            uploadFailed = {},
            // As the app gates them: after this process's first pull, which the run makes.
            uploads = SchoolUploads(rig.home.gate, appScope, w.dataCache) { _, _ -> },
            uploadOwedWithdrawn = { semester, signIn -> rig.pushApi.uploadOwedWithdrawn(w.dataCache, semester, emptyList(), signIn) },
        )
        workers = backgroundSyncWorkerFactory(context, w, rig.home, settingsSyncAt(context, w, client, idleScope), idleScope, termSync)
        val _ = startWithdrawnTurns(context, appScope, w.appPrefs, w.displayChoices) { w.auth.authState.value }
        // The watch has begun once the switches' flow has it.
        until("nothing watches the switch") { w.displayChoices.watchers > 0 }
    }

    @After
    fun tearDown() {
        appScope.cancel()
        workThread.shutdown()
    }

    private fun course(no: String) = Course.fromSchedule(no, "Course $no", schedule = mapOf(2 to listOf("3")), moodleIdNumber = "$term$no")

    private fun until(what: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (!condition()) {
            check(System.nanoTime() < deadline) { what }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(2)
        }
    }

    private fun syncs() = WorkManager.getInstance(context).getWorkInfosByTag(BackgroundSyncWorker::class.java.name).get()

    /** Turns the switch, gives the sync that queues its network, and waits for the run's end. */
    private fun turn(on: Boolean, rows: JSONArray = JSONArray()) {
        backend.answer("GET /sync/full", 200, JSONObject().put("current_revision", 3).put("server_hlc", 1_793_000_000_000_000L).put("assignments", JSONArray()).put("courses", rows).put("course_tombstones", JSONArray()).toString())
        assertTrue(w.displayChoices.set(ClassTableSwitch.WITHDRAWN, on, signIn))
        until("no sync was queued") { syncs().any { it.state == WorkInfo.State.ENQUEUED && it.runAttemptCount == 0 } }
        val sync = syncs().single { it.state == WorkInfo.State.ENQUEUED && it.runAttemptCount == 0 }
        WorkManagerTestInitHelper.getTestDriver(context)!!.setAllConstraintsMet(sync.id)
        // Moodle is out of reach here, so the run ends asking for another.
        until("the sync never ended") { syncs().single { it.id == sync.id }.let { it.state.isFinished || it.runAttemptCount > 0 && it.state == WorkInfo.State.ENQUEUED } }
        WorkManager.getInstance(context).cancelWorkById(sync.id).result.get()
    }

    private fun uploads(): List<Triple<List<String>, List<String>, List<String>>> = backend.received("POST /sync/courses/upload").map { request ->
        val body = JSONObject(request.body)
        fun nos(key: String) = body.optJSONArray(key)?.let { list -> List(list.length()) { list.getJSONObject(it).getString("course_no") } }.orEmpty()
        Triple(nos("courses"), nos("withdrawn_courses"), body.optJSONArray("roster_terms")?.let { terms -> List(terms.length()) { terms.getString(it) } }.orEmpty())
    }

    @Test
    fun `each turn of the switch uploads the term's roster with what it now says`() {
        runBlocking { w.dataCache.saveCourses(listOf(course(TAKEN), course(LEFT)), term, signIn) }

        turn(on = true)
        assertEquals(listOf(Triple(listOf(TAKEN), listOf(LEFT), listOf(term))), uploads())

        turn(on = false)
        assertEquals(Triple(listOf(TAKEN), emptyList<String>(), listOf(term)), uploads().last())
        assertTrue("an empty list, not none", JSONObject(backend.received("POST /sync/courses/upload").last().body).has("withdrawn_courses"))
        assertEquals(2, uploads().size)
    }

    /** The term's roster is then no answer, and goes in no upload. */
    @Test
    fun `turned on with every course of the term withdrawn from, it uploads them`() {
        runBlocking {
            w.dataCache.saveCourses(listOf(course(LEFT)), term, signIn)
            val _ = org.ntust.app.tigerduck.data.WithdrawnCourses.takeOff(w.dataCache, term, ListedCourses(emptyList(), setOf(LEFT)), null, signIn, System.currentTimeMillis()) { emptySet() }
        }
        listed = ListedCourses(emptyList(), setOf(LEFT))

        turn(on = true)

        assertEquals(listOf(Triple(emptyList<String>(), listOf(LEFT), emptyList<String>())), uploads())
    }

    /** The run's pull comes before its fetch, which is what empties the term here. */
    @Test
    fun `a run that itself finds the term's last course withdrawn from uploads it, and none with the switch off`() {
        runBlocking { w.dataCache.saveCourses(listOf(course(LEFT)), term, signIn) }
        listed = ListedCourses(emptyList(), setOf(LEFT))

        turn(on = true)
        assertEquals(emptyList<Course>(), runBlocking { w.dataCache.loadCourses(term) })
        assertEquals(listOf(Triple(emptyList<String>(), listOf(LEFT), emptyList<String>())), uploads())

        turn(on = false)
        assertEquals("the backend keeps a mark whatever an empty term says", 1, uploads().size)
    }

    /** As it lands in a run of the class table's settings, which may itself follow a sync. */
    @Test
    fun `the switch as another device turned it syncs nothing more, and the next sync says what it says`() {
        runBlocking { w.dataCache.saveCourses(listOf(course(TAKEN), course(LEFT)), term, signIn) }
        val pulled = ScheduleDisplayDocument(mapOf(ClassTableSwitch.WITHDRAWN to Stamped(true, DocumentStamp.of(Instant.now()))))
        val _ = runBlocking { w.displayChoices.scheduleDisplay.adopt(pulled, signIn) }
        assertTrue(w.appPrefs.showWithdrawnCourses.value)
        repeat(50) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }
        assertEquals(0, syncs().size)
        assertTrue(backend.endpoints().none { it.startsWith("POST /sync") || it == "GET /sync/full" })
    }

    private companion object {
        const val TAKEN = "XA1000001"
        const val LEFT = "XB1000002"
    }
}
