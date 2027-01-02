package org.ntust.app.tigerduck.sync

import android.app.Application
import android.content.Context
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.auth.AccountWorld
import org.ntust.app.tigerduck.auth.ScriptedBackend
import org.ntust.app.tigerduck.auth.accountWorld
import org.ntust.app.tigerduck.data.CourseColorStore
import org.ntust.app.tigerduck.data.MoodleColorBook
import org.ntust.app.tigerduck.data.MoodleColorStore
import org.ntust.app.tigerduck.data.PendingCourseOverrides
import org.ntust.app.tigerduck.data.model.MoodleColorState
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.network.resolveAnnouncementEndpoint
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.sync.reconcile.ColorFill
import org.ntust.app.tigerduck.sync.reconcile.LocalChoices
import org.ntust.app.tigerduck.ui.screen.classtable.CourseColorPick
import org.ntust.app.tigerduck.ui.screen.home.HomeSyncState
import org.ntust.app.tigerduck.ui.screen.settings.shownColorChanges
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The automatic course colors over whole pulls against a backend that settles by stamps
 * ([FakeTigerSync]): they go up, change nothing on this phone as they come back, give way to
 * another device's, and two phones end on one color. Made-up accounts and courses.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AutomaticColorsSyncTest {

    private val context = RuntimeEnvironment.getApplication()
    private val backend = ScriptedBackend(under = "/v4")
    private val server = FakeTigerSync()
    private val rules = V4WriteRules()
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val idleScope = CoroutineScope(Job().apply { cancel() })
    private val book get() = MoodleColorBook.shared

    private lateinit var w: AccountWorld
    private lateinit var rig: AppSyncRig
    private lateinit var signIn: SignIn
    private lateinit var term: String

    // The course of each override PATCH, in order.
    private val patched = java.util.concurrent.CopyOnWriteArrayList<String>()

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
        val scripted = backend.client.newBuilder().apply { interceptors().add(0, server) }.build()
        val client = appBackendClient(prefs, scripted, rules)
        w = accountWorld(context, context.getSharedPreferences("tigerduck_credentials", Context.MODE_PRIVATE), appScope, idleScope, backend = client, backendLogin = client)
        rig = appSyncRig(context, w, client, DeviceClocks.WALL, appScope, idleScope, oldEntryTimeAt(context, 1_760_000_000_000L))
        runBlocking {
            assertTrue(w.auth.login("B00015999", "made-up-password"))
            w.credentials.v3Tokens.save("access-1", "refresh-1", Long.MAX_VALUE)
        }
        signIn = w.sessions.school.signIns.current
        term = w.dataCache.currentSemesterCode()
        w.appPrefs.semesterCatalogTerms = listOf(term, PAST)
        book.clear()
        listen()
    }

    @After
    fun tearDown() {
        appScope.cancel()
        book.clear()
    }

    private fun listen(meanwhile: (String) -> Unit = {}) {
        server.before = { method, path ->
            if (method == "PATCH" && path.endsWith("/override")) {
                patched += path.removePrefix("courses/").removeSuffix("/override")
                meanwhile(path)
            }
        }
    }

    private fun course(t: String, no: String, hex: String? = null) = Course(courseNo = no, courseName = no, moodleIdNumber = "$t$no", customColorHex = hex)

    private fun show(t: String, vararg courses: Course) = runBlocking {
        w.dataCache.saveCourses(courses.toList(), t, signIn)
        if (t == term) state.allCourses.value = courses.toList()
        // The screens give each its color as they show it.
        book.reconcile(courses.toList(), t)
        for (c in courses) server.rows["client:$t:${c.courseNo}"] = FakeTigerSync.Row(
            JSONObject().put("course_key", "client:$t:${c.courseNo}").put("semester", t).put("course_no", c.courseNo).put("course_name", c.courseName)
                .put("moodle_id", c.moodleIdNumber).put("source", "roster"),
            null,
        )
        assertTrue(w.appPrefs.school.syncedCategories.set(SyncCategory.entries.mapTo(mutableSetOf()) { it.stored }, signIn))
    }

    // The background's, whose fills are done when it is.
    private fun pull(mode: SyncMode = SyncMode.BACKGROUND) = runBlocking {
        assertEquals(SyncOutcome.SYNCED, rig.home.synchronizer.sync(mode, signIn, state.takeIf { mode == SyncMode.FOREGROUND }))
        assertEquals(emptyList<String>(), rules.refused)
    }

    private fun shown(t: String = term): Map<String, String> = runBlocking { CourseColorPick.shownHexes(w.dataCache.loadCourses(t)) }

    private fun serverColors(t: String = term): Map<String, String> = server.overrides.filterKeys { ":$t:" in it }
        .mapNotNull { (key, held) -> held.color?.value?.let { key.substringAfterLast(':') to it } }.toMap()

    private fun setOnServer(t: String, no: String, hex: String, hlc: Long) {
        server.overrides.getOrPut("client:$t:$no") { FakeTigerSync.Override() }.color = FakeTigerSync.Stamped(hex, hlc)
    }

    @Test
    fun `the colors shown go up, come back as they are, and are sent once`() {
        book.load(saved = null, legacyIdents = emptySet())
        show(term, course(term, "CA1"), course(term, "CB2"), course(term, "CC3"), course(term, "CD4"))
        val before = shown()

        pull()

        assertEquals(before, serverColors())
        assertEquals(1_000L, server.overrides.getValue("client:$term:CA1").color?.hlc)
        repeat(2) { pull() }
        assertEquals("nothing moved on this phone", before, shown())
        assertEquals("and nothing went again", 4, patched.size)
        assertEquals("no choice of the student's", 0, runBlocking { w.dataCache.loadCourses(term) }.count(book::isPicked))
    }

    @Test
    fun `Home's pull sends them too`() {
        show(term, course(term, "CA1"))
        val before = shown()

        pull(SyncMode.FOREGROUND)

        eventually { serverColors() == before }
    }

    @Test
    fun `a past term's colors the backend lacks go, and one another device chose there stays`() {
        show(PAST, course(PAST, "CA1"), course(PAST, "CB2"))
        show(term, course(term, "CZ1"))
        setOnServer(PAST, "CB2", "#123456", server.now())

        pull()

        assertEquals(mapOf("CA1" to shown(PAST).getValue("CA1"), "CB2" to "#123456"), serverColors(PAST))
    }

    /** A second phone's fills land between this one's snapshot and its own: the same stamp, so the first stays, on both. */
    @Test
    fun `of two phones filling at once the first wins, and neither sends again`() {
        show(term, course(term, "CA1"))
        val mine = shown().getValue("CA1")
        val theirs = if (mine == "#4ECDC4") "#FF6B6B" else "#4ECDC4"
        listen { setOnServer(term, "CA1", theirs, 1_000L) }

        pull()

        assertEquals("the backend's color shows here at once", theirs, shown().getValue("CA1"))
        listen()
        repeat(2) { pull() }
        assertEquals(mapOf("CA1" to theirs), serverColors())
        assertEquals(1, patched.size)
    }

    @Test
    fun `a pick waiting or made meanwhile is not filled over, and another device's pick is taken`() {
        show(term, course(term, "CA1"), course(term, "CB2"))
        setOnServer(term, "CB2", "#123456", server.now())
        // Picked while CA1's fill is out: the answer names another color.
        listen { path ->
            if (path.contains("CA1") && patched.size == 1) {
                setOnServer(term, "CA1", "#222222", 1_000L)
                runBlocking { w.dataCache.saveCourses(w.dataCache.loadCourses(term).map { if (it.courseNo == "CA1") it.copy(customColorHex = "#333333") else it }, term, signIn) }
            }
        }

        pull()

        assertEquals("#333333", shown().getValue("CA1"))
        assertEquals("#123456", shown().getValue("CB2"))
        assertEquals("#123456", serverColors().getValue("CB2"))
    }

    @Test
    fun `nothing goes while the colors wait for the re-enable check`() {
        show(term, course(term, "CA1"))
        assertTrue(w.appPrefs.school.pendingConflictCategories.set(setOf("course_colors"), signIn))
        pull()
        assertEquals(emptyList<String>(), patched)

        w.appPrefs.school.pendingConflictCategories.set(emptySet(), signIn)
        pull()
        assertEquals(1, patched.size)
    }

    @Test
    fun `after a reset elsewhere the colors go stamped just after it`() {
        show(term, course(term, "CA1"))
        server.resets[term] = 1_792_000_000_000_000L

        pull()

        assertEquals(1_792_000_000_001_000L, server.overrides["client:$term:CA1"]?.color?.hlc)
    }

    /** Two courses an older build left on one color: the later keeps it, and the other's new one goes just after its old. */
    @Test
    fun `a course moved off a duplicate goes up just after the backend's own`() {
        show(term, course(term, "CA1"), course(term, "CB2"))
        setOnServer(term, "CA1", "#123456", 1_792_000_000_000_000L)
        setOnServer(term, "CB2", "#123456", 1_792_000_000_500_000L)

        pull()

        assertEquals("#123456", serverColors().getValue("CB2"))
        assertNotEquals("#123456", serverColors().getValue("CA1"))
        assertEquals(1_792_000_000_001_000L, server.overrides.getValue("client:$term:CA1").color?.hlc)
        assertEquals(serverColors(), shown())
    }

    @Test
    fun `a Moodle id found after its course's color went up still moves the course, here and on the backend`() {
        book.load(saved = null, legacyIdents = emptySet())
        show(term, course(term, "CA1"))
        repeat(2) { pull() }
        val automatic = serverColors().getValue("CA1")
        assertEquals("it came back", automatic, runBlocking { w.dataCache.loadCourses(term) }.single().customColorHex)

        book.setIds(mapOf("${term}CA1" to 4127))
        repeat(2) { pull() }

        assertNotEquals("#AF8C4C", automatic)
        assertEquals("#AF8C4C", shown().getValue("CA1"))
        assertEquals("#AF8C4C", serverColors().getValue("CA1"))
        assertEquals("just after the fill, under any pick", 2_000L, server.overrides.getValue("client:$term:CA1").color?.hlc)
        assertEquals("settled", emptyMap<String, String>(), book.late())
        assertEquals("#AF8C4C", runBlocking { w.dataCache.loadCourses(term) }.single().customColorHex)
        val sent = patched.size
        pull()
        assertEquals(sent, patched.size)
    }

    @Test
    fun `a color another device chose ends the wait for the Moodle id`() {
        book.load(saved = null, legacyIdents = emptySet())
        show(term, course(term, "CA1"))
        repeat(2) { pull() }
        val automatic = serverColors().getValue("CA1")
        // The very color it has already.
        setOnServer(term, "CA1", automatic, server.now())
        pull()

        book.setIds(mapOf("${term}CA1" to 4127))
        pull()

        assertEquals(automatic, shown().getValue("CA1"))
        assertEquals(automatic, serverColors().getValue("CA1"))
    }

    /** The backend's other device filled first: its color shows, and is still no pick, so the Moodle id moves the course for both. */
    @Test
    fun `another device's automatic color ends no wait, taken in a pull or from a fill's answer`() {
        for (inAnswer in listOf(false, true)) {
            server.dropAll()
            patched.clear()
            book.clear()
            book.load(saved = null, legacyIdents = emptySet())
            show(term, course(term, "CA1"))
            val theirs = if (shown().getValue("CA1") == "#4ECDC4") "#FF6B6B" else "#4ECDC4"
            if (inAnswer) listen { if (patched.size == 1) setOnServer(term, "CA1", theirs, 1_000L) } else setOnServer(term, "CA1", theirs, 1_000L)
            book.reconcile(runBlocking { w.dataCache.loadCourses(term) })

            pull()
            val stored = runBlocking { w.dataCache.loadCourses(term) }
            assertEquals(theirs, stored.single().customColorHex)
            // The screens lay their lists out again.
            book.reconcile(stored)
            assertTrue("no pick, in the answer $inAnswer", !book.isPicked(stored.single()))

            book.setIds(mapOf("${term}CA1" to 4127))
            repeat(2) { pull() }
            assertEquals("#AF8C4C", shown().getValue("CA1"))
            assertEquals("#AF8C4C", serverColors().getValue("CA1"))
            listen()
        }
    }

    /** A late move meets another device's automatic color: the move stays, and goes just after it. */
    @Test
    fun `another device's automatic color does not undo a late Moodle id's move`() {
        book.load(saved = null, legacyIdents = emptySet())
        show(term, course(term, "CA1"))
        book.reconcile(runBlocking { w.dataCache.loadCourses(term) })
        book.setIds(mapOf("${term}CA1" to 4127))
        listen { if (patched.size == 1) setOnServer(term, "CA1", "#FF6B6B", 1_000L) }

        repeat(3) { pull() }

        assertEquals("#AF8C4C", shown().getValue("CA1"))
        assertEquals("#AF8C4C", serverColors().getValue("CA1"))
        assertEquals(emptyMap<String, String>(), book.late())
    }

    /** The move hid the very color another device then chose: the stored list stays as it is, and the screens hear of it all the same. */
    @Test
    fun `a fill's answer that uncovers the color stored already is told to the screens`() = runBlocking {
        book.load(saved = null, legacyIdents = emptySet())
        show(term, course(term, "CA1"))
        repeat(2) { pull() }
        val stored = serverColors().getValue("CA1")
        book.setIds(mapOf("${term}CA1" to 4127))
        book.reconcile(w.dataCache.loadCourses(term))
        assertEquals("#AF8C4C", shown().getValue("CA1"))
        setOnServer(term, "CA1", stored, server.now())
        var told = 0

        testAutomaticColors(w, rig.home.overrides, rig.pushApi, appScope) { told++ }.send(listOf(ColorFill(term, "CA1", "#AF8C4C", 2_000L)), signIn)

        assertEquals(stored, shown().getValue("CA1"))
        assertEquals(1, told)
    }

    /** Greptile on #1016: the answer's color for one course is the very one the student just gave another. */
    @Test
    fun `a fill's answer moves no pick of another course's`() {
        show(term, course(term, "CA1"), course(term, "CB2"))
        var picked = false
        listen { path ->
            if ("CA1" in path && !picked) {
                picked = true
                setOnServer(term, "CA1", "#123456", 1_000L)
                runBlocking {
                    w.dataCache.saveCourses(w.dataCache.loadCourses(term).map { if (it.courseNo == "CB2") it.copy(customColorHex = "#123456") else it }, term, signIn)
                    rig.home.overrides.queueAsOldest(
                        PendingCourseOverrides.Change("${term}CB2", colorHex = "#123456", semester = term, courseNo = "CB2"), signIn, DeviceClocks.WALL.now(),
                    )
                }
            }
        }

        pull()

        assertEquals("#123456", shown().getValue("CB2"))
        assertNotEquals("the other moves off it", "#123456", shown().getValue("CA1"))
        listen()
        repeat(3) { pull() }
        assertEquals("#123456", shown().getValue("CB2"))
        assertEquals(serverColors(), shown())
        assertEquals("#123456", serverColors().getValue("CB2"))
    }

    /** DeepSeek on #1016: added by hand, a course has no Moodle id, and what went up as automatic came back over a pick never sent. */
    @Test
    fun `a color chosen for a course with no Moodle id goes up and stays, reset or kept by Use Local`() = runBlocking {
        val added = Course(courseNo = "CH4", courseName = "By hand", isManual = true)
        show(term, added)
        repeat(2) { pull() }
        val automatic = serverColors().getValue("CH4")
        assertEquals("one of Moodle's ten, by its number", "#569E9E", automatic)
        assertEquals(automatic, shown().getValue("CH4"))

        w.dataCache.saveCourses(listOf(added.copy(customColorHex = "#111111")), term, signIn)
        rig.home.overrides.queue(shownColorChanges(w.dataCache.loadCourses(term), term), rig.home.overrides.reserveVersion(), signIn)
        repeat(2) { pull() }
        assertEquals("the pick", "#111111", serverColors().getValue("CH4"))
        assertEquals("#111111", shown().getValue("CH4"))

        val store = CourseColorStore(w.dataCache, w.widgetUpdater, rig.home.overrides, MoodleColorStore(java.io.File(context.noBackupFilesDir, "t.json"), w.dataCache, MoodleColorBook()) { null })
        store.resetAllColors(signIn)
        repeat(2) { pull() }
        assertEquals("the reset gives back the one its number gives", automatic, shown().getValue("CH4"))
        assertEquals(automatic, serverColors().getValue("CH4"))
        assertTrue("and that is no pick", !book.isPicked(w.dataCache.loadCourses(term).single()))

        w.dataCache.saveCourses(listOf(added.copy(customColorHex = "#654321")), term, signIn)
        rig.home.overrides.queue(shownColorChanges(w.dataCache.loadCourses(term), term), rig.home.overrides.reserveVersion(), signIn)
        repeat(2) { pull() }
        assertEquals("Use Local's", "#654321", shown().getValue("CH4"))
        assertEquals("#654321", serverColors().getValue("CH4"))
    }

    /** Every request, whatever it is: giving, taking or moving an automatic color must never ask for the next pull or send. */
    @Test
    fun `colors by number settle, each pull its one read, before and after Moodle lists the course`() {
        book.load(saved = null, legacyIdents = emptySet())
        val requests = java.util.concurrent.CopyOnWriteArrayList<String>()
        server.before = { method, path ->
            requests += "$method $path"
            // A loop ends here, not with the machine's memory.
            if (requests.size > MOST_REQUESTS) throw java.io.IOException("the app keeps sending: ${requests.takeLast(4)}")
        }
        val byHand = Course(courseNo = "CH4", courseName = "By hand", isManual = true)
        show(term, byHand, course(term, "CA1"))
        fun written() = requests.filterNot { it.startsWith("GET ") }

        repeat(5) { pull() }
        assertEquals("one fill a course: $requests", 2, written().size)
        assertEquals(mapOf("CH4" to "#569E9E", "CA1" to "#00A685"), serverColors())
        requests.clear()
        repeat(3) { pull() }
        assertEquals("nothing left to send", emptyList<String>(), written())
        val perPull = requests.size / 3

        // Moodle lists the one added by hand, by its term and number: it moves, once.
        requests.clear()
        book.setIds(mapOf("${term}CH4" to 4127))
        repeat(5) { pull() }
        assertEquals("one move: $requests", 1, written().size)
        assertEquals(mapOf("CH4" to "#AF8C4C", "CA1" to "#00A685"), serverColors())
        assertEquals(serverColors(), shown())
        assertEquals("and no pull of its own", 5 * perPull + 1, requests.size)
    }

    /** The class table's fetch: Moodle's ids are saved over the list as it was, and then the course has its idnumber. */
    @Test
    fun `a course added by hand here or on another device moves for all in the fetch that finds it on Moodle`() {
        for (t in listOf(term, PAST)) for (elsewhere in listOf(false, true)) {
            val case = "${if (t == term) "current" else "past"} term, added elsewhere $elsewhere"
            server.dropAll()
            patched.clear()
            book.clear()
            val added = Course(courseNo = "CH4", courseName = "By hand", isManual = true)
            show(t, added)
            if (elsewhere) setOnServer(t, "CH4", "#569E9E", 1_000L)
            repeat(2) { pull() }
            assertEquals(case, mapOf("CH4" to "#569E9E"), serverColors(t))

            runBlocking {
                val before = w.dataCache.loadCourses(t)
                val store = CourseColorStore(w.dataCache, w.widgetUpdater, rig.home.overrides, MoodleColorStore(java.io.File(context.noBackupFilesDir, "t.json"), w.dataCache, MoodleColorBook()) { null })
                store.saveMoodleIds(mapOf("${t}CH4" to 4127), setOf(4127), before, t, signIn)
                val listed = before.map { it.copy(moodleIdNumber = "${t}CH4") }
                w.dataCache.saveCourses(listed, t, signIn)
                book.reconcile(listed)
            }

            assertEquals(case, mapOf("CH4" to "#AF8C4C"), shown(t))
            repeat(2) { pull() }
            assertEquals(case, mapOf("CH4" to "#AF8C4C"), serverColors(t))
            assertEquals(case, mapOf("CH4" to "#AF8C4C"), shown(t))
            assertEquals(case, emptyMap<String, String>(), book.late())
            assertTrue(case, runBlocking { w.dataCache.loadCourses(t) }.none(book::isPicked))
        }
    }

    /** A pick made by an older build, which sent none of such a course, goes again as old as can be once the backend lost the term. */
    @Test
    fun `a color of a past term's course with no Moodle id goes up again once the backend holds nothing of the term`() = runBlocking {
        show(term, course(term, "CZ1"))
        w.dataCache.saveCourses(listOf(Course(courseNo = "CH4", courseName = "By hand", isManual = true, customColorHex = "#654321")), PAST, signIn)
        val nothing = rig.syncApi.fetchFullSync(signIn)

        LocalChoices(w.dataCache, rig.home.marks, rig.home.ignores, rig.home.overrides, rig.home.deletes).queueUnstored(SyncCategory.COURSE_COLORS, nothing, signIn)

        assertTrue(SyncField.color(SyncField.courseKey(PAST, "CH4")) in rig.home.overrides.heldFields())
    }

    /** DeepSeek on #1016: Settings may read the colors before any screen loaded the book. */
    @Test
    fun `what Settings compares and sends reads the Moodle colors, loaded first`() = runBlocking {
        show(term, course(term, "CA1", "#111111"), course(term, "CB2"))
        // The store's load, which the screens would have asked for.
        book.loadWith { book.load(MoodleColorState(known = listOf("${term}CB2"), moodle = mapOf("${term}CB2" to "#AF8C4C")), emptySet()) }
        try {
            val sent = shownColorChanges(w.dataCache.loadCourses(term), term).associate { it.courseNo to it.colorHex }

            assertEquals("#AF8C4C", sent["CB2"])
        } finally {
            book.loadWith {}
        }
    }

    @Test
    fun `a course the school dropped is not filled, and one the backend has no row of waits for its upload`() {
        show(term, course(term, "CA1"), course(term, "CB2"))
        server.rows.getValue("client:$term:CA1").course.put("enrollment_status", "dropped")
        server.rows.remove("client:$term:CB2")

        pull()

        assertNull(serverColors()["CA1"])
        assertTrue(patched.none { it.endsWith("CA1") })
    }

    private fun eventually(check: () -> Boolean) {
        val until = System.nanoTime() + 10_000_000_000
        while (!check()) {
            assertTrue("timed out", System.nanoTime() < until)
            Thread.sleep(10)
        }
    }

    private companion object {
        const val PAST = "1101"
        const val MOST_REQUESTS = 200
    }
}
