package org.ntust.app.tigerduck.sync

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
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
import org.ntust.app.tigerduck.network.resolveAnnouncementEndpoint
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.sync.reconcile.LocalChoices
import org.ntust.app.tigerduck.ui.screen.home.HomeSyncState
import org.ntust.app.tigerduck.ui.screen.home.LocalEdits
import org.ntust.app.tigerduck.ui.screen.settings.ReenableCheck
import org.ntust.app.tigerduck.ui.screen.settings.UseServer
import org.ntust.app.tigerduck.ui.screen.settings.markForReenableCheck
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

/**
 * Course sync off and on again. The backend drops a student's courses, their settings, tombstones
 * and marks once no device syncs them, which is no clear by the student: the phone's own colors,
 * names, ignored courses, hides, hand-added courses and ignored assignments stay, and go up again.
 * A clear, an un-ignore or a class table reset made on another device still arrives. Over the
 * app's own wiring and a backend that keeps its rules ([FakeTigerSync]). Made-up account and courses.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SyncBackOnTest {

    private val context = RuntimeEnvironment.getApplication()
    private val backend = ScriptedBackend()
    private val server = FakeTigerSync()
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val idleScope = CoroutineScope(Job().apply { cancel() })

    private lateinit var w: AccountWorld
    private lateinit var rig: AppSyncRig
    private lateinit var signIn: SignIn
    private lateinit var term: String
    private lateinit var check: ReenableCheck
    private val asked = mutableListOf<String>()
    private val edits = LocalEdits()

    // The full syncs asked for (ReenableCheck.askFullSync), as Home hears them.
    private val fullSyncs = AtomicInteger()

    private val state = HomeSyncState(
        ignoredAssignmentIds = MutableStateFlow(emptySet()),
        ignoredCourseKeys = MutableStateFlow(emptySet()),
        allAssignments = MutableStateFlow(emptyList()),
        allCourses = MutableStateFlow(emptyList()),
        conflicts = MutableStateFlow(emptyList()),
        pendingOverrides = mutableSetOf(),
    )

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        val prefs = AppPreferences(context)
        prefs.announcementApiBaseUrlOverride = "http://127.0.0.1:9/v4"
        // Never the real backend, even past the scripted one.
        assumeTrue(resolveAnnouncementEndpoint(prefs).overrideApplied)
        val rules = V4WriteRules()
        val scripted = backend.client.newBuilder().apply { interceptors().add(0, server) }.build()
        val client = appBackendClient(prefs, scripted, rules)
        val credentialPrefs = context.getSharedPreferences("tigerduck_credentials", Context.MODE_PRIVATE)
        w = accountWorld(context, credentialPrefs, appScope, idleScope, backend = client, backendLogin = client)
        rig = appSyncRig(context, w, client, DeviceClocks.WALL, appScope, idleScope, oldEntryTimeAt(context, 1_760_000_000_000L))
        runBlocking {
            assertTrue(w.auth.login("B00015999", "made-up-password"))
            w.credentials.v3Tokens.save("access-1", "refresh-1", Long.MAX_VALUE)
        }
        signIn = w.sessions.school.signIns.current
        term = w.dataCache.currentSemesterCode()
        w.appPrefs.semesterCatalogTerms = listOf(term, PAST)
        val home = rig.home
        check = ReenableCheck(
            w.appPrefs, rig.syncApi, w.dataCache, w.semesterCatalog, home.ignores, w.auth, w.sessions, appScope, context,
            LocalChoices(w.dataCache, home.marks, home.ignores, home.overrides, home.deletes), edits,
        )
        choose()
        appScope.launch(Dispatchers.Unconfined) { edits.fullSyncs.collect { fullSyncs.incrementAndGet() } }
    }

    @After
    fun tearDown() {
        appScope.cancel()
    }

    /** The student's own choices in two terms, every kind of them, on this phone and on the backend. */
    private fun choose() = runBlocking {
        for (t in listOf(PAST, term)) {
            w.dataCache.saveCourses(
                listOf(
                    Course(courseNo = "CA1", courseName = "Colored", moodleIdNumber = "${t}CA1", customColorHex = "#123456"),
                    Course(courseNo = "CB2", courseName = "Ignored", moodleIdNumber = "${t}CB2"),
                    Course(courseNo = "CH4", courseName = "By hand", isManual = true),
                ),
                t, signIn,
            )
        }
        state.allCourses.value = w.dataCache.loadCourses(term)
        w.dataCache.saveCourseCustomNames(mapOf("CB2" to mapOf("en" to "Mine")), signIn)
        w.dataCache.saveIgnoredCourses(setOf("$PAST:CB2", "$term:CB2"), signIn)
        w.dataCache.saveDeletedCourseNos(setOf("$PAST:CD3", "$term:CD3"), signIn)
        w.dataCache.saveIgnoredAssignments(setOf("7"), signIn)
        state.ignoredAssignmentIds.value = setOf("7")
        repeat(2) { pull() }
        assertServerHasThem()
    }

    private suspend fun pull(mode: SyncMode = SyncMode.FOREGROUND) {
        assertEquals(SyncOutcome.SYNCED, rig.home.synchronizer.sync(mode, signIn, state.takeIf { mode == SyncMode.FOREGROUND }))
    }

    /** The class table's switch off, which stops every category, the backend's cleanup, then on again. */
    private fun offAndOn(
        flip: (Boolean) -> Unit = { w.appPrefs.syncCourses = it },
        categories: Collection<SyncCategory> = SyncCategory.entries,
        meanwhile: () -> Unit = server::dropAll,
    ) {
        flip(false)
        meanwhile()
        categories.forEach { markForReenableCheck(w.appPrefs, it.stored, signedIn = true, signIn) }
        flip(true)
        assertEquals("the check holds them", categories.size, held().size)
        val before = fullSyncs.get()
        check.switchedOn { asked += it.description }
        val until = System.nanoTime() + 10_000_000_000
        while (fullSyncs.get() == before && asked.isEmpty()) {
            assertTrue("timed out", System.nanoTime() < until)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    private fun held() = w.appPrefs.school.pendingConflictCategories.get()

    private fun assertPhoneHasThem() = runBlocking {
        for (t in listOf(PAST, term)) {
            val courses = w.dataCache.loadCourses(t).associateBy { it.courseNo }
            assertEquals("$t: the courses", setOf("CA1", "CB2", "CH4"), courses.keys)
            assertEquals("$t: the color", "#123456", courses.getValue("CA1").customColorHex)
        }
        assertEquals("the name", mapOf("CB2" to mapOf("en" to "Mine")), w.dataCache.loadCourseCustomNames())
        assertEquals("the ignored courses", setOf("$PAST:CB2", "$term:CB2"), w.dataCache.loadIgnoredCourses())
        assertEquals("the hides", setOf("$PAST:CD3", "$term:CD3"), w.dataCache.loadDeletedCourseNos())
        assertEquals("the ignored assignments", setOf("7"), w.dataCache.loadIgnoredAssignments())
    }

    private fun assertServerHasThem() {
        for (t in listOf(PAST, term)) {
            assertEquals("$t: the courses", setOf("CA1", "CB2", "CH4"), server.rows.keys.filter { ":$t:" in it }.map { it.substringAfterLast(':') }.toSet())
            assertEquals("$t: by hand", "user_added", server.rows.getValue("client:$t:CH4").course.getString("source"))
            assertEquals("$t: the color", "#123456", server.overrides["client:$t:CA1"]?.color?.value)
            assertEquals("$t: the name", "Mine", server.overrides["client:$t:CB2"]?.names?.get("en")?.value)
            assertEquals("$t: the ignore", true, server.overrides["client:$t:CB2"]?.ignore?.value)
            assertEquals("$t: the hide", "hide", server.tombstones["client:$t:CD3"]?.kind)
        }
        assertEquals("the mark", "ignored", server.marks["7"]?.value)
    }

    @Test
    fun `every choice of the student's outlives course sync off and on, and goes up again`() = runBlocking {
        offAndOn()

        assertEquals("nothing to ask about", emptyList<String>(), asked)
        assertEquals("and the full sync that uploads the courses is asked for at once", 1, fullSyncs.get())
        pull()
        assertPhoneHasThem()
        pull()
        assertPhoneHasThem()
        assertServerHasThem()
    }

    /** TigerSync's own switch, and Assignments' alone, whose cleanup takes the marks and leaves the courses. */
    @Test
    fun `the main switch and the Assignments switch off and on take no choice away either`() = runBlocking {
        offAndOn(flip = { w.appPrefs.cloudSyncEnabled = it })
        repeat(2) { pull() }
        assertPhoneHasThem()
        assertServerHasThem()

        offAndOn(flip = { w.appPrefs.syncAssignments = it }, listOf(SyncCategory.ASSIGNMENTS)) { server.marks.clear() }
        repeat(2) { pull() }
        assertEquals(emptyList<String>(), asked)
        assertPhoneHasThem()
        assertServerHasThem()
    }

    /** Off and on again and again: what went up as the oldest goes up as the oldest once more. */
    @Test
    fun `the choices outlive a second time off and on`() = runBlocking {
        repeat(2) {
            offAndOn()
            repeat(2) { pull() }
        }

        assertPhoneHasThem()
        assertServerHasThem()
    }

    /** A check with a question asks for no sync, which its answer does; a switch with nothing to check asks at once. */
    @Test
    fun `a full sync is asked for once nothing is left to ask, and at once with nothing to check`() = runBlocking {
        offAndOn { server.overrides.getValue("client:$term:CA1").color = FakeTigerSync.Stamped("#00FF00", server.now()) }
        assertEquals(1, asked.size)
        assertEquals(0, fullSyncs.get())

        w.appPrefs.school.pendingConflictCategories.set(emptySet(), signIn)
        check.switchedOn { asked += it.description }
        assertEquals(1, fullSyncs.get())
        assertEquals(1, asked.size)
    }

    /** The class table's fetch may upload the term before the next pull: rows with none of its choices. */
    @Test
    fun `an upload between the switch and the pull takes no choice away`() = runBlocking {
        offAndOn()
        for (t in listOf(PAST, term)) rig.pushApi.uploadCourses(w.dataCache.loadCourses(t), t, signIn, resend = true)

        repeat(2) { pull() }

        assertPhoneHasThem()
        assertServerHasThem()
    }

    /** Another device back on first, whose upload has the courses and none of the choices this phone alone has. */
    @Test
    fun `a device back on first with fewer choices takes none away`() = runBlocking {
        offAndOn {
            server.dropAll()
            server.now()
            for (no in listOf("CA1", "CB2", "CH4")) for (t in listOf(PAST, term)) {
                val row = JSONObject().put("semester", t).put("course_no", no).put("course_name", no).put("course_key", "client:$t:$no")
                    .put("source", if (no == "CH4") "user_added" else "roster").put("schedule_json", JSONObject())
                server.rows["client:$t:$no"] = FakeTigerSync.Row(row, addedHlc = 0L.takeIf { no == "CH4" })
            }
            server.marks["7"] = FakeTigerSync.Stamped("ignored", 0L)
            // Left out: the backend has the courses with no names, which the check asks about.
            runBlocking { w.dataCache.saveCourseCustomNames(emptyMap(), signIn) }
        }
        assertEquals(emptyList<String>(), asked)

        repeat(2) { pull() }

        assertEquals("#123456", w.dataCache.loadCourses(term).single { it.courseNo == "CA1" }.customColorHex)
        assertEquals("#123456", server.overrides["client:$term:CA1"]?.color?.value)
        assertEquals(setOf("$PAST:CB2", "$term:CB2"), w.dataCache.loadIgnoredCourses())
        assertEquals(setOf("$PAST:CD3", "$term:CD3"), w.dataCache.loadDeletedCourseNos())
    }

    /** The backend's copy dropped with the switches on here, as by an operator, or by a cleanup that lands late. */
    @Test
    fun `a pull of a backend that dropped everything clears nothing, in Home's mode and the background's`() = runBlocking {
        for (mode in listOf(SyncMode.BACKGROUND, SyncMode.FOREGROUND)) {
            server.dropAll()
            pull(mode)
            assertPhoneHasThem()
        }
        pull()
        assertServerHasThem()
    }

    /** A reset of every term, by an app before 4.0, outlives the cleanup and refuses the oldest. */
    @Test
    fun `an old reset of every term does not stop the choices from going up again`() = runBlocking {
        server.fullReset = 1_700_000_000_000_000L

        offAndOn()
        repeat(2) { pull() }

        assertPhoneHasThem()
        assertServerHasThem()
    }

    @Test
    fun `clears made on another device while this phone was off arrive`() = runBlocking {
        offAndOn {
            val now = server.now()
            server.overrides.getValue("client:$term:CA1").color = FakeTigerSync.Stamped(null, now)
            server.resetTerm(PAST)
        }
        assertEquals("the color and the reset are no question", emptyList<String>(), asked)

        repeat(2) { pull() }

        assertEquals(null, w.dataCache.loadCourses(term).single { it.courseNo == "CA1" }.customColorHex)
        assertEquals("the reset takes the past term's ignore", setOf("$term:CB2"), w.dataCache.loadIgnoredCourses())
        assertTrue("$PAST has its reset, not the old color", server.overrides["client:$PAST:CA1"]?.color?.value == null)
    }

    @Test
    fun `an un-ignore and an add-back made on another device arrive with sync on`() = runBlocking {
        val now = server.now()
        server.overrides.getValue("client:$term:CB2").ignore = FakeTigerSync.Stamped(false, now)
        server.tombstones.remove("client:$term:CD3")
        val row = JSONObject().put("semester", term).put("course_no", "CD3").put("course_name", "Back").put("course_key", "client:$term:CD3")
            .put("source", "roster").put("schedule_json", JSONObject())
        server.rows["client:$term:CD3"] = FakeTigerSync.Row(row, addedHlc = now)
        server.marks["7"] = FakeTigerSync.Stamped("none", now)

        pull()

        assertEquals(setOf("$PAST:CB2"), w.dataCache.loadIgnoredCourses())
        assertEquals(setOf("$PAST:CD3"), w.dataCache.loadDeletedCourseNos())
        assertEquals(emptySet<String>(), w.dataCache.loadIgnoredAssignments())
    }

    /** Use Server takes the server's copy of the term it has, and leaves the term it has nothing of. */
    @Test
    fun `Use Server keeps the choices of a term the backend holds nothing of`() = runBlocking {
        server.dropAll()
        val row = JSONObject().put("semester", term).put("course_no", "CA1").put("course_name", "Colored").put("course_key", "client:$term:CA1")
            .put("source", "roster").put("schedule_json", JSONObject())
        server.rows["client:$term:CA1"] = FakeTigerSync.Row(row, addedHlc = null)
        w.dataCache.saveCourseCustomNames(mapOf("CB2" to mapOf("en" to "Mine"), "CA1" to mapOf("en" to "Both")), signIn)
        val checked = rig.syncApi.fetchFullSync(signIn)
        val home = rig.home

        UseServer({ w.appPrefs.syncCourses }, w.dataCache, w.semesterCatalog, home.ignores, home.marks, home.overrides, rig.syncApi::fetchFullSync)
            .adopt(SyncCategory.entries.map { it.stored }, checked, signIn)
        repeat(2) { pull() }

        assertEquals(setOf("$PAST:CB2"), w.dataCache.loadIgnoredCourses())
        assertTrue("$PAST:CD3" in w.dataCache.loadDeletedCourseNos())
        assertEquals("#123456", w.dataCache.loadCourses(PAST).single { it.courseNo == "CA1" }.customColorHex)
        assertEquals(null, w.dataCache.loadCourses(term).single { it.courseNo == "CA1" }.customColorHex)
        assertEquals("no mark is stored, so none is cleared", setOf("7"), w.dataCache.loadIgnoredAssignments())
    }

    private companion object {
        const val PAST = "1141"
    }
}
