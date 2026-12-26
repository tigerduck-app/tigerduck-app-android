package org.ntust.app.tigerduck.sync

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.auth.AccountWorld
import org.ntust.app.tigerduck.auth.ScriptedBackend
import org.ntust.app.tigerduck.auth.accountWorld
import org.ntust.app.tigerduck.data.PendingCourseOverrides
import org.ntust.app.tigerduck.data.model.Assignment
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
import java.util.Date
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
            LocalChoices(w.dataCache, home.marks, home.ignores, home.overrides, home.deletes, w.appPrefs), edits,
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

    private fun enrolled(t: String) =
        server.rows.filter { (key, row) -> ":$t:" in key && row.course.optString("enrollment_status") != "dropped" }.keys.map { it.substringAfterLast(':') }.toSet()

    private fun assertServerHasThem() {
        for (t in listOf(PAST, term)) {
            assertEquals("$t: the courses", setOf("CA1", "CB2", "CH4"), enrolled(t))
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
        for (t in listOf(PAST, term)) rig.pushApi.uploadCourses(w.dataCache.loadCourses(t), t, signIn)
        offAndOn()
        // The very list the backend accepted before, which the upload ledger would hold back for hours.
        for (t in listOf(PAST, term)) rig.pushApi.uploadCourses(w.dataCache.loadCourses(t), t, signIn)
        assertEquals("it went", setOf("CA1", "CB2", "CH4"), enrolled(term))

        repeat(2) { pull() }

        assertPhoneHasThem()
        assertServerHasThem()
    }

    /** The backend holds the automatic colors too, of the past term as well: this phone shows the same, and asks nothing about them. */
    @Test
    fun `automatic colors on the backend are no difference to ask about`() = runBlocking {
        rig.home.synchronizer.sync(SyncMode.BACKGROUND, signIn, null)
        assertNotNull(server.overrides["client:$PAST:CB2"]?.color)
        assertNotNull(server.overrides["client:$term:CB2"]?.color)

        // Another device picked one in the past term, whose colors no pull takes here.
        offAndOn(categories = listOf(SyncCategory.COURSE_COLORS)) {
            server.overrides.getValue("client:$PAST:CB2").color = FakeTigerSync.Stamped("#00FF00", server.now())
        }

        assertEquals(emptyList<String>(), asked)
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

    /**
     * "Show withdrawn courses" on: [term] keeps a course withdrawn from beside its others, [EMPTIED]
     * nothing but one, each with a name of the student's own, and [term] one the student deleted.
     */
    private suspend fun withdraw() {
        w.appPrefs.showWithdrawnCourses.value = true
        w.appPrefs.semesterCatalogTerms = listOf(term, PAST, EMPTIED)
        fun left(no: String, t: String) = Course(courseNo = no, courseName = "Left $no", moodleIdNumber = "$t$no")
        w.dataCache.withdrawnRows.update(term, signIn) { listOf(left("CW5", term), left("CX6", term)) }
        w.dataCache.withdrawnRows.update(EMPTIED, signIn) { listOf(left("CW7", EMPTIED)) }
        w.dataCache.updateCourseCustomNames(signIn) { it + mapOf("CW5" to mapOf("en" to "Gone"), "CW7" to mapOf("en" to "Gone too")) }
        for (no in listOf("CW5", "CW7")) {
            val t = if (no == "CW5") term else EMPTIED
            rig.home.overrides.queueAsOldest(PendingCourseOverrides.Change("$t$no", customName = w.dataCache.loadCourseCustomNames().getValue(no).getValue("en"), locale = "en", semester = t, courseNo = no), signIn)
        }
        w.dataCache.hideDeletedCourse("CX6", term, course = null, signIn = signIn)
        rig.home.deletes.send(term, "CX6", signIn)
        rig.pushApi.uploadCourses(w.dataCache.loadCourses(term), term, signIn, resend = true)
        repeat(2) { pull() }
        assertWithdrawnKept()
    }

    private suspend fun assertWithdrawnKept() {
        assertEquals(listOf("CW5"), w.dataCache.withdrawnRows.toUpload(term).map { it.courseNo })
        assertEquals(listOf("CW7"), w.dataCache.withdrawnRows.toUpload(EMPTIED).map { it.courseNo })
        assertEquals("no course of the term's own", setOf("CA1", "CB2", "CH4"), w.dataCache.loadCourses(term).mapTo(HashSet()) { it.courseNo })
        assertEquals(emptyList<Course>(), w.dataCache.loadCourses(EMPTIED))
        assertTrue("the deleted one stays deleted", "$term:CX6" in w.dataCache.loadDeletedCourseNos())
        assertEquals(mapOf("en" to "Gone"), w.dataCache.loadCourseCustomNames()["CW5"])
        assertEquals(mapOf("en" to "Gone too"), w.dataCache.loadCourseCustomNames()["CW7"])
        for (key in listOf("client:$term:CW5", "client:$EMPTIED:CW7")) {
            assertEquals("$key marked on the backend", true, server.rows[key]?.course?.optBoolean("withdrawn"))
        }
        assertEquals("Gone", server.overrides["client:$term:CW5"]?.names?.get("en")?.value)
        assertEquals("Gone too", server.overrides["client:$EMPTIED:CW7"]?.names?.get("en")?.value)
        assertEquals("hide", server.tombstones["client:$term:CX6"]?.kind)
    }

    @Test
    fun `the courses withdrawn from outlive course sync off and on, a term of nothing else and a deleted one included`() = runBlocking {
        withdraw()

        offAndOn()
        assertEquals("nothing to ask about", emptyList<String>(), asked)
        repeat(3) { pull() }

        assertWithdrawnKept()
        assertServerHasThem()
    }

    /** With no switch turned here, the upload ledger still holds the term as accepted. */
    @Test
    fun `a pull of a backend that dropped everything sends a term withdrawn from whole again`() = runBlocking {
        withdraw()
        server.dropAll()

        repeat(3) { pull() }

        assertWithdrawnKept()
    }

    /** The setting off: no upload names them, and none of their names waits for a row no upload makes. */
    @Test
    fun `with withdrawn courses not shown, sync off and on keeps them here and leaves nothing waiting`() = runBlocking {
        withdraw()
        w.appPrefs.showWithdrawnCourses.value = false

        offAndOn()
        repeat(3) { pull() }

        assertEquals(listOf("CW7"), w.dataCache.withdrawnRows.toUpload(EMPTIED).map { it.courseNo })
        assertEquals(mapOf("en" to "Gone"), w.dataCache.loadCourseCustomNames()["CW5"])
        assertEquals(mapOf("en" to "Gone too"), w.dataCache.loadCourseCustomNames()["CW7"])
        assertEquals(emptyList<Any>(), w.dataCache.loadPendingCourseOverrides())
        assertTrue(server.rows.keys.none { it.endsWith("CW7") })
        assertServerHasThem()
    }

    /** A withdrawal's own upload may be the first after the cleanup: its row says nothing of the term's other choices. */
    @Test
    fun `a term the backend holds only a withdrawn course of keeps its choices, and its courses go up`() = runBlocking {
        server.dropAll()
        val row = JSONObject().put("semester", term).put("course_no", "CW5").put("course_name", "Left").put("course_key", "client:$term:CW5")
            .put("source", "roster").put("schedule_json", JSONObject()).put("enrollment_status", "dropped").put("withdrawn", true)
        server.rows["client:$term:CW5"] = FakeTigerSync.Row(row, addedHlc = null)

        repeat(3) { pull() }

        assertPhoneHasThem()
        assertServerHasThem()
        assertEquals(listOf("CW5"), w.dataCache.withdrawnRows.toUpload(term).map { it.courseNo })
    }

    /** Another device kept sync on: a row of a course withdrawn from, or dropped, is on neither side's class table. */
    @Test
    fun `a withdrawn course on the backend is no difference to ask about`() = runBlocking {
        withdraw()

        offAndOn { }

        assertEquals(emptyList<String>(), asked)
        repeat(2) { pull() }
        assertWithdrawnKept()
    }

    /**
     * The cleanup takes the assignments too, and the first pulls come before this phone uploads them:
     * the mark waits for that upload with no tries used up, and goes right after it.
     */
    @Test
    fun `an ignored assignment waits for its assignment's upload, and goes with no pull after it`() = runBlocking {
        val seven = Assignment(assignmentId = "7", courseNo = "CA1", courseName = "Colored", title = "Seven", dueDate = Date(0))
        w.dataCache.saveAssignments(listOf(seven), signIn)
        offAndOn {
            server.dropAll()
            server.unlistedAssignments += "7"
        }
        var refused = 0
        server.before = { method, path -> if (method == "PATCH" && path == "assignments/7/override" && "7" in server.unlistedAssignments) refused++ }
        repeat(6) { pull() }
        assertEquals("asked once, then it waits", 1, refused)

        rig.pushApi.uploadAssignments(listOf(seven), signIn)

        assertEquals("ignored", server.marks["7"]?.value)
        assertEquals(emptySet<String>(), rig.home.marks.ids())
        assertEquals(false, rig.home.marks.holdsUnsynced())
    }

    /** The refresh stopped as its upload lands: that list is not sent again for hours, so the mark must go now. */
    @Test
    fun `an ignored assignment goes though what uploaded its assignment is called off`() = runBlocking {
        val seven = Assignment(assignmentId = "7", courseNo = "CA1", courseName = "Colored", title = "Seven", dueDate = Date(0))
        w.dataCache.saveAssignments(listOf(seven), signIn)
        offAndOn {
            server.dropAll()
            server.unlistedAssignments += "7"
        }
        pull()
        lateinit var refresh: Job
        server.before = { _, path -> if (path == "assignments/upload") refresh.cancel() }

        refresh = launch(Dispatchers.IO, start = CoroutineStart.LAZY) { rig.pushApi.uploadAssignments(listOf(seven), signIn) }
        refresh.join()

        assertTrue(refresh.isCancelled)
        assertEquals("ignored", server.marks["7"]?.value)
        assertEquals(emptySet<String>(), rig.home.marks.ids())
    }

    /**
     * An ignored assignment of a term long past, which neither the backend nor this phone lists any
     * more: it can never go up, so a sign-out does not warn of it once the backend has said so.
     */
    @Test
    fun `an ignored assignment nobody lists any more is no unsynced data`() = runBlocking {
        val marks = rig.home.marks
        w.dataCache.saveAssignments(emptyList(), signIn)
        server.unlistedAssignments += "7"
        offAndOn()
        assertTrue("until the backend answers", marks.holdsUnsynced())

        pull()

        assertEquals("still ignored here, and waiting", setOf("7"), marks.ids())
        assertEquals(setOf("7"), w.dataCache.loadIgnoredAssignments())
        assertEquals(false, marks.holdsUnsynced())
        // One this phone lists goes up with its assignment, so it still counts.
        w.dataCache.saveAssignments(listOf(Assignment(assignmentId = "7", courseNo = "CA1", courseName = "Colored", title = "Seven", dueDate = Date(0))), signIn)
        assertTrue(marks.holdsUnsynced())
        marks.send("8", "ignored", signIn)
        rig.pushApi.uploadAssignments(w.dataCache.loadAssignments(), signIn)
        assertEquals("sent once the backend lists it", emptySet<String>(), marks.ids())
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

    /**
     * The choices are old, whatever refuses the oldest stamp: an edit another device makes between
     * this phone's snapshot and its sends is newer than each of them.
     */
    @Test
    fun `after an old reset of every term, another device's newer edits win over each choice sent again`() = runBlocking {
        server.fullReset = server.now() - 30L * 86_400 * 1_000_000
        // A term no other device touches, with a course added by hand.
        w.appPrefs.semesterCatalogTerms = listOf(term, PAST, EMPTIED)
        w.dataCache.saveCourses(listOf(Course(courseNo = "CH8", courseName = "By hand too", isManual = true)), EMPTIED, signIn)
        fun rosterRow(no: String) = JSONObject().put("semester", term).put("course_no", no).put("course_name", no)
            .put("course_key", "client:$term:$no").put("source", "roster").put("schedule_json", JSONObject())
        // The other device's edits are of the moment after each snapshot, which this phone reads a while later.
        var meanwhile = 0L
        server.after = { method, path ->
            if (method == "GET" && path == "full") {
                meanwhile = server.now()
                Thread.sleep(50)
            }
        }
        server.before = { method, path ->
            if (method == "DELETE" && path.endsWith("$term:CD3") && "client:$term:CD3" !in server.rows) {
                server.rows["client:$term:CD3"] = FakeTigerSync.Row(rosterRow("CD3"), addedHlc = meanwhile)
            }
            if (method == "PATCH" && path.contains("$term:") && "client:$term:CA1" !in server.rows) {
                for (no in listOf("CA1", "CB2")) server.rows["client:$term:$no"] = FakeTigerSync.Row(rosterRow(no), addedHlc = null)
                server.overrides["client:$term:CA1"] = FakeTigerSync.Override().apply { color = FakeTigerSync.Stamped("#00FF00", meanwhile) }
                server.overrides["client:$term:CB2"] = FakeTigerSync.Override().apply {
                    ignore = FakeTigerSync.Stamped(false, meanwhile)
                    names["en"] = FakeTigerSync.Stamped("Theirs", meanwhile)
                }
            }
            // The past term's upload names its hand-added course, which the other device has just removed.
            if (method == "POST" && path == "courses/upload" && "client:$PAST:CH4" !in server.tombstones) {
                server.tombstones["client:$PAST:CH4"] = FakeTigerSync.Tombstone("remove", meanwhile)
            }
        }
        offAndOn()

        repeat(3) { pull() }

        assertEquals("#00FF00", server.overrides["client:$term:CA1"]?.color?.value)
        assertEquals(false, server.overrides["client:$term:CB2"]?.ignore?.value)
        assertEquals("Theirs", server.overrides["client:$term:CB2"]?.names?.get("en")?.value)
        assertTrue("the hide lost to the add", "client:$term:CD3" in server.rows && "client:$term:CD3" !in server.tombstones)
        assertTrue("the hand-add lost to the removal", "client:$PAST:CH4" !in server.rows)
        val here = w.dataCache.loadCourses(term).associateBy { it.courseNo }
        assertEquals("#00FF00", here.getValue("CA1").customColorHex)
        assertTrue("$term:CB2" !in w.dataCache.loadIgnoredCourses())
        assertTrue("$term:CD3" !in w.dataCache.loadDeletedCourseNos())
        // What no other device touched is restored all the same.
        assertEquals("#123456", server.overrides["client:$PAST:CA1"]?.color?.value)
        assertEquals("hide", server.tombstones["client:$PAST:CD3"]?.kind)
        assertEquals("user_added", server.rows["client:$EMPTIED:CH8"]?.course?.optString("source"))
    }

    /** Not the cleanup: another device, on an app from before 4.0, resets every term, after this phone last synced. */
    @Test
    fun `a new reset of every term made on another device clears the choices`() = runBlocking {
        server.resetAll()

        repeat(3) { pull() }

        assertCleared()
    }

    @Test
    fun `a new reset of every term made while this phone was off clears the choices once it is back on`() = runBlocking {
        offAndOn(meanwhile = server::resetAll)
        // The names have always been asked about: the reset took them, and this phone has them.
        assertEquals(1, asked.size)
        UseServer({ w.appPrefs.syncCourses }, w.dataCache, w.semesterCatalog, rig.home.ignores, rig.home.marks, rig.home.overrides, rig.syncApi::fetchFullSync)
            .adopt(SyncCategory.entries.map { it.stored }, rig.syncApi.fetchFullSync(signIn), signIn)
        w.appPrefs.school.pendingConflictCategories.set(emptySet(), signIn)
        repeat(3) { pull() }
        assertCleared()
    }

    private suspend fun assertCleared() {
        assertNotEquals("the color", "#123456", w.dataCache.loadCourses(term).single { it.courseNo == "CA1" }.customColorHex)
        assertEquals("the names", emptyMap<String, Map<String, String>>(), w.dataCache.loadCourseCustomNames())
        assertEquals("the ignored courses", emptySet<String>(), w.dataCache.loadIgnoredCourses())
        assertEquals("the hides", emptySet<String>(), w.dataCache.loadDeletedCourseNos())
        assertTrue("and none is on the backend again", server.overrides.values.all { it.color?.value != "#123456" && it.names.isEmpty() && it.ignore?.value != true })
        assertTrue(server.tombstones.isEmpty())
    }

    /** A hide from before hides had terms: its number alone, which each term with the course means. */
    @Test
    fun `a legacy hide outlives a backend that dropped everything, in Home's mode and the background's`() = runBlocking {
        for (mode in listOf(SyncMode.BACKGROUND, SyncMode.FOREGROUND)) {
            w.dataCache.saveDeletedCourseNos(setOf("CA1"), signIn)
            server.dropAll()

            pull(mode)
            val hides = w.dataCache.loadDeletedCourseNos()
            assertTrue("$mode: $hides", "CA1" in hides || setOf("$term:CA1", "$PAST:CA1").all { it in hides })
        }
        repeat(2) { pull() }
        for (t in listOf(PAST, term)) assertEquals("hide", server.tombstones["client:$t:CA1"]?.kind)
        assertTrue("client:$term:CA1" !in server.rows)
    }

    @Test
    fun `a withdrawn course's name goes with a reset of its term made on another device`() = runBlocking {
        withdraw()
        server.resetTerm(term)

        repeat(2) { pull() }

        assertEquals(null, w.dataCache.loadCourseCustomNames()["CW5"])
        assertEquals("the other term's stays", mapOf("en" to "Gone too"), w.dataCache.loadCourseCustomNames()["CW7"])
    }

    /** Renamed while uploads named the course, and sent once they no longer do: no row comes, so it waits for none. */
    @Test
    fun `a waiting name of a withdrawn course is let go once withdrawn courses are not shown`() = runBlocking {
        withdraw()
        server.dropAll()
        rig.home.overrides.queueAsOldest(PendingCourseOverrides.Change("${EMPTIED}CW7", customName = "Gone too", locale = "en", semester = EMPTIED, courseNo = "CW7"), signIn)
        w.appPrefs.showWithdrawnCourses.value = false

        repeat(3) { pull() }

        assertEquals(emptyList<Any>(), w.dataCache.loadPendingCourseOverrides())
        assertEquals("it stays here", mapOf("en" to "Gone too"), w.dataCache.loadCourseCustomNames()["CW7"])
    }

    @Test
    fun `clears made on another device while this phone was off arrive, over an old reset of every term too`() = runBlocking {
        // Later than it, the past term's own reset still takes what it cleared.
        server.fullReset = server.now() - 30L * 86_400 * 1_000_000
        offAndOn {
            val now = server.now()
            server.overrides.getValue("client:$term:CA1").color = FakeTigerSync.Stamped(null, now)
            server.resetTerm(PAST)
        }
        assertEquals("the color and the reset are no question", emptyList<String>(), asked)

        repeat(2) { pull() }

        assertEquals(null, w.dataCache.loadCourses(term).single { it.courseNo == "CA1" }.customColorHex)
        assertEquals("the reset takes the past term's ignore", setOf("$term:CB2"), w.dataCache.loadIgnoredCourses())
        assertTrue("$PAST has its reset, not the old color", server.overrides["client:$PAST:CA1"]?.color?.value != "#123456")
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
        // Kept by number, whatever the term, and the past term's are no copy the server has.
        val names = mapOf("CB2" to mapOf("en" to "Mine"), "CA1" to mapOf("en" to "Both"))
        assertEquals(names, w.dataCache.loadCourseCustomNames())
        repeat(2) { pull() }
        assertEquals(names, w.dataCache.loadCourseCustomNames())

        assertEquals(setOf("$PAST:CB2"), w.dataCache.loadIgnoredCourses())
        assertTrue("$PAST:CD3" in w.dataCache.loadDeletedCourseNos())
        assertEquals("#123456", w.dataCache.loadCourses(PAST).single { it.courseNo == "CA1" }.customColorHex)
        assertNotEquals("#123456", w.dataCache.loadCourses(term).single { it.courseNo == "CA1" }.customColorHex)
        assertEquals("no mark is stored, so none is cleared", setOf("7"), w.dataCache.loadIgnoredAssignments())
    }

    private companion object {
        const val PAST = "1141"
        const val EMPTIED = "1132"
    }
}
