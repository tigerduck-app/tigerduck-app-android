package org.ntust.app.tigerduck.ui.screen.home

import android.app.Application
import android.content.Context
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.auth.AccountWorld
import org.ntust.app.tigerduck.auth.ScriptedBackend
import org.ntust.app.tigerduck.auth.accountWorld
import org.ntust.app.tigerduck.data.DataMigration
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.network.resolveAnnouncementEndpoint
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.sync.DeviceClocks
import org.ntust.app.tigerduck.sync.V4WriteRules
import org.ntust.app.tigerduck.sync.appBackendClient
import org.ntust.app.tigerduck.sync.appSyncRig
import org.ntust.app.tigerduck.sync.oldEntryTimeAt
import org.ntust.app.tigerduck.ui.screen.settings.REENABLE_CATEGORIES
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.Date

/**
 * An assignment marked done before the update, ignored since, and un-ignored by its student while
 * the backend still holds `locally_completed`: `none` goes up, and nothing brings the ignore back.
 * From the update's own migration, through Home's taps and full syncs over the real files, queue
 * and clients. Made-up account.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class FormerDoneMarkTest {

    private val context = RuntimeEnvironment.getApplication()
    private val backend = ScriptedBackend(under = "/v4")
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val idleScope = CoroutineScope(Job().apply { cancel() })
    private val done = File(context.filesDir, "TigerDuckData/marked_completed_assignments.json")

    /** The app's process: its stores, its sync, and Home, which read the files as they are. */
    private inner class Process {
        val w: AccountWorld = accountWorld(context, credentialPrefs(), appScope, idleScope, backend = client)
        private val rig = appSyncRig(context, w, client, DeviceClocks.WALL, appScope, idleScope, oldEntryTimeAt(context, FIRST_RUN_MS)).home
        val signIn: SignIn get() = w.sessions.school.signIns.current

        init {
            assertEquals(DataMigration.Outcome.Ok, DataMigration(context, w.appPrefs, w.credentials, w.sessions).run())
        }

        private val saves = Channel<Triple<String, String, SignIn>>(Channel.UNLIMITED)
        val state = HomeSyncState(
            ignoredAssignmentIds = MutableStateFlow(runBlocking { w.dataCache.loadIgnoredAssignments() }),
            ignoredCourseKeys = MutableStateFlow(emptySet()),
            allAssignments = MutableStateFlow(emptyList()),
            allCourses = MutableStateFlow(emptyList()),
            conflicts = MutableStateFlow(emptyList()),
            pendingOverrides = mutableSetOf(),
        )

        /** A tap on Ignore or its undo, its save landed; what it returns ends with its send. */
        fun tapIgnore(): Deferred<Unit> {
            val sent = CompletableDeferred<Unit>()
            HomeMarkWrites(
                state.ignoredAssignmentIds, state.pendingOverrides, saves,
                { id, status, signIn -> rig.marks.send(id, status, signIn); sent.complete(Unit) },
                appScope,
            ) {}.toggle(assignment, signIn)
            runBlocking {
                val (id, status, signIn) = saves.receive()
                w.dataCache.updateIgnoredAssignments(signIn) { ignored, _ -> AssignmentOverrideReconciler.withStatus(ignored, id, status) }
            }
            return sent
        }

        suspend fun pull(serverHolds: String, serverHlc: Long = LATER_HLC) {
            backend.answer("GET /sync/full", 200, snapshot(serverHolds, serverHlc))
            rig.sync.pull(state, signIn)
        }

        suspend fun pull() = rig.sync.pull(state, signIn)

        fun waiting(): List<String?> = runBlocking { w.dataCache.loadUnsentMarks().map { it.status } }

        fun assertIgnored(expected: Boolean, at: String) {
            val ids = if (expected) setOf(ID) else emptySet()
            assertEquals("$at, on screen", ids, state.ignoredAssignmentIds.value)
            assertEquals("$at, on disk", ids, runBlocking { w.dataCache.loadIgnoredAssignments() })
            assertEquals("$at, nothing asked", emptyList<AssignmentSyncConflict>(), state.conflicts.value)
        }
    }

    private lateinit var client: OkHttpClient
    private lateinit var app: Process

    private fun credentialPrefs() = context.getSharedPreferences("tigerduck_credentials", Context.MODE_PRIVATE)

    /** Signed in and synced before, "7" marked done here and on the backend, then the update's first start. */
    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        val prefs = AppPreferences(context)
        prefs.announcementApiBaseUrlOverride = "http://127.0.0.1:9/v4"
        // Never the real backend, even past the scripted one.
        assumeTrue(resolveAnnouncementEndpoint(prefs).overrideApplied)
        // Each PATCH's answer carries the backend's clock, as /v4's do.
        val clocked = OkHttpClient.Builder().addInterceptor { chain ->
            val answer = chain.proceed(chain.request())
            if (chain.request().method != "PATCH" || !answer.isSuccessful) answer
            else answer.newBuilder().header("X-TigerSync-Clock", ACK_HLC.toString()).build()
        }
        backend.client.interceptors.forEach { clocked.addInterceptor(it) }
        client = appBackendClient(prefs, clocked.build(), V4WriteRules())
        app = Process()
        runBlocking {
            assertTrue(app.w.auth.login(STUDENT, "made-up-password"))
            app.w.credentials.v3Tokens.save("access-1", "refresh-1", Long.MAX_VALUE)
        }
        app.w.appPrefs.school.syncedCategories.set(REENABLE_CATEGORIES, app.signIn)
        app.w.appPrefs.school.assignmentMarksSyncedOnce.set(true, app.signIn)
        done.parentFile!!.mkdirs()
        done.writeText("""["$ID"]""")
        app.w.appPrefs.dataSchemaVersion = 9
        app = Process()
        assertFalse("the migration took the marks", done.exists())
    }

    @After
    fun tearDown() {
        appScope.cancel()
    }

    private val assignment = Assignment(assignmentId = ID, courseNo = "CS1001", courseName = "Calculus", title = "Homework", dueDate = Date(0))

    private fun snapshot(status: String, serverHlc: Long) = JSONObject(
        """{"current_revision": 2, "server_hlc": $serverHlc, "assignments": [], "courses": [], "course_overrides": [],
        "assignment_overrides": [{"moodle_assignment_id": $ID, "local_status": "$status", "local_status_hlc": $MARKED_HLC}]}""",
    ).toString()

    private fun sent(): List<String> = backend.received(PATCH).map { JSONObject(it.body).getString("local_status") }

    @Test
    fun `un-ignoring sends none, and no later pull or start brings the ignore back`() = runBlocking {
        app.pull("locally_completed")
        app.assertIgnored(true, "after the update")

        withTimeout(10_000) { app.tapIgnore().await() }
        assertEquals(listOf("none"), sent())
        app.assertIgnored(false, "after the tap")

        app.pull("none")
        app.assertIgnored(false, "after the pull")
        app = Process()
        app.assertIgnored(false, "after a restart")
        app.pull("none")
        app.assertIgnored(false, "after the restart's pull")
        assertEquals("nothing more goes", listOf("none"), sent())
    }

    @Test
    fun `a none that failed is kept through a pull of the done mark and a restart, and goes next`() = runBlocking {
        // The tap's send, and the drain the pull starts with.
        backend.answer(PATCH, 500, 500)
        withTimeout(10_000) { app.tapIgnore().await() }
        assertEquals(listOf<String?>("none"), app.waiting())

        app.pull("locally_completed")
        app.assertIgnored(false, "the pull landed before the PATCH")
        assertEquals("both failed", listOf("none", "none"), sent())

        app = Process()
        app.assertIgnored(false, "after a restart")
        app.pull("none")
        assertEquals("the restart's sync sent it", listOf("none", "none", "none"), sent())
        assertEquals(emptyList<String?>(), app.waiting())
        app.assertIgnored(false, "after it went")
    }

    @Test
    fun `a pull under way at the tap does not bring the done mark back while the PATCH is out`() = runBlocking {
        val get = backend.hold("GET /sync/full").apply { body = snapshot("locally_completed", BEFORE_ACK_HLC) }
        val patch = backend.hold(PATCH)
        val pull = appScope.async { app.pull() }
        withTimeout(10_000) { get.arrived.await() }
        val tap = app.tapIgnore()
        withTimeout(10_000) { patch.arrived.await() }

        get.release(200)
        withTimeout(10_000) { pull.await() }
        app.assertIgnored(false, "the pull landed first")

        patch.release(200)
        withTimeout(10_000) { tap.await() }
        app.pull("none")
        app.assertIgnored(false, "after both")
        assertEquals(listOf("none"), sent())
    }

    @Test
    fun `a snapshot older than the PATCH's answer does not bring the done mark back`() = runBlocking {
        val get = backend.hold("GET /sync/full").apply { body = snapshot("locally_completed", BEFORE_ACK_HLC) }
        val pull = appScope.async { app.pull() }
        withTimeout(10_000) { get.arrived.await() }
        withTimeout(10_000) { app.tapIgnore().await() }
        assertEquals("nothing waits any more", emptyList<String?>(), app.waiting())

        get.release(200)
        withTimeout(10_000) { pull.await() }

        app.assertIgnored(false, "after the older snapshot")
        assertEquals(listOf("none"), sent())
    }

    private companion object {
        const val STUDENT = "B00015999"
        const val ID = "7"
        const val PATCH = "PATCH /sync/assignments/$ID/override"
        const val FIRST_RUN_MS = 1_760_000_000_000L
        const val MARKED_HLC = 1_792_000_000_000_000L
        const val BEFORE_ACK_HLC = 1_793_000_000_000_000L
        const val ACK_HLC = 1_793_000_000_000_500L
        const val LATER_HLC = 1_793_000_000_001_000L
    }
}
