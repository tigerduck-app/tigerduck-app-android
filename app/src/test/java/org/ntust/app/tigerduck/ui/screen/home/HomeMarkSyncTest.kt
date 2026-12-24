package org.ntust.app.tigerduck.ui.screen.home

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.ntust.app.tigerduck.academic.AcademicCalendarStore
import org.ntust.app.tigerduck.data.MarkWriter
import org.ntust.app.tigerduck.data.TOOK
import org.ntust.app.tigerduck.data.UnsentMarks
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.model.UnsentMark
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.push.BackendSyncResult
import org.ntust.app.tigerduck.push.parseFullSync
import org.ntust.app.tigerduck.sync.AckClock
import org.ntust.app.tigerduck.sync.reconcile.PullHolds
import org.ntust.app.tigerduck.ui.screen.home.AssignmentOverrideReconciler.STATUS_IGNORED
import org.ntust.app.tigerduck.ui.screen.settings.categoriesSwitchedOn
import java.io.IOException
import org.ntust.app.tigerduck.util.JvmContext
import org.ntust.app.tigerduck.util.testSignIn

/**
 * Home's mark step as `HomeBackendSync` builds it ([AssignmentMarkStep.over]),
 * over real preferences and files, with only the backend faked.
 */
class HomeMarkSyncTest {

    private lateinit var prefs: AppPreferences
    private lateinit var cache: DataCache
    private lateinit var unsent: UnsentMarks
    private lateinit var step: AssignmentMarkStep

    private var backendUp = true
    private val sent = mutableListOf<Pair<Int, String>>()

    private val send: suspend (Int, String) -> Unit = { id, status ->
        if (!backendUp) throw IOException("offline")
        sent += id to status
    }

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
        val context = JvmContext()
        prefs = AppPreferences(context)
        cache = DataCache(context, AcademicCalendarStore(context, OkHttpClient(), prefs))
        // Sending as with TigerSync on, which the fdroid build never is.
        unsent = UnsentMarks(
            cache,
            MarkWriter { id, status, _, _, _ ->
                send(id, status)
                TOOK
            },
            records = { prefs.syncAssignments },
            sends = { prefs.syncAssignments },
        )
        step = AssignmentMarkStep.over(prefs, cache)
    }

    private fun server(ignored: Set<String> = emptySet()) = BackendSyncResult(
        ignoredIds = ignored,
        courseOverrides = emptyList(),
        serverCourseNos = emptySet(),
        currentRevision = 1,
    )

    /** What `HomeBackendSync.pull` passes: the switch as read with the other categories. */
    private suspend fun fullSync(result: BackendSyncResult) =
        step.pull(state, result, syncsMarks = "assignments" in categoriesSwitchedOn(prefs), signIn = testSignIn(), holds = PullHolds(1L, AckClock()))

    @Test
    fun `with the Assignments switch off a full sync leaves this phone's marks alone`() = runTest {
        // tigerduck-app-android#209: the switch keeps this phone's marks
        // apart from the server's, as on iOS.
        prefs.syncAssignments = false
        cache.saveIgnoredAssignments(setOf("1"), testSignIn())

        fullSync(server(ignored = setOf("2")))

        assertEquals(setOf("1"), cache.loadIgnoredAssignments())
    }

    @Test
    fun `a mark tapped while its PATCH fails outlives the next sync and goes up after it`() = runTest {
        prefs.school.assignmentMarksSyncedOnce.set(true, testSignIn())
        backendUp = false
        // What HomeMarkWrites does for a tap.
        cache.saveIgnoredAssignments(setOf("3"), testSignIn())
        state.ignoredAssignmentIds.value = setOf("3")
        unsent.send("3", STATUS_IGNORED, testSignIn())

        // The next sync: the retry fails too, and the server holds no marks.
        unsent.drain(testSignIn())
        fullSync(server())

        assertEquals(setOf("3"), cache.loadIgnoredAssignments())

        backendUp = true
        unsent.drain(testSignIn())

        assertEquals(listOf(3 to STATUS_IGNORED), sent)
        assertEquals(emptySet<String>(), unsent.ids())
    }

    /**
     * A done mark an older build queued: this phone shows the assignment as ignored while it waits,
     * as it goes, just as it was made, and once the server has it, with nothing to ask about.
     */
    @Test
    fun `a done mark queued before the update is ignored here before and after it is sent`() = runTest {
        backendUp = false
        cache.saveIgnoredAssignments(setOf("3"), testSignIn())
        state.ignoredAssignmentIds.value = setOf("3")
        cache.saveUnsentMarks(listOf(UnsentMark("3", "locally_completed", madeAtMs = 1_790_000_000_000L)), testSignIn())

        unsent.drain(testSignIn())
        fullSync(server())
        assertEquals("while it waits", setOf("3"), cache.loadIgnoredAssignments())

        backendUp = true
        unsent.drain(testSignIn())
        assertEquals(listOf(3 to "locally_completed"), sent)

        val snapshot = parseFullSync(
            JSONObject(
                """{"current_revision": 2, "assignments": [],
                "assignment_overrides": [{"moodle_assignment_id": 3, "local_status": "locally_completed"}]}""",
            ),
        )
        fullSync(snapshot)

        assertEquals("once the server has it", setOf("3"), cache.loadIgnoredAssignments())
        assertEquals(setOf("3"), state.ignoredAssignmentIds.value)
        assertEquals(emptyList<AssignmentSyncConflict>(), state.conflicts.value)
        assertEquals("nothing more goes", 1, sent.size)
    }

    /** The backend may hold the ignore of a former done mark as `archived`: the same mark, sync after sync. */
    @Test
    fun `an archived mark on the server leaves a former done mark ignored, and sends nothing`() = runTest {
        prefs.school.assignmentMarksSyncedOnce.set(true, testSignIn())
        cache.saveIgnoredAssignments(setOf("3"), testSignIn())
        state.ignoredAssignmentIds.value = setOf("3")
        val written = cache.assignmentMarksVersion.value
        val snapshot = parseFullSync(
            JSONObject(
                """{"current_revision": 2, "assignments": [],
                "assignment_overrides": [{"moodle_assignment_id": 3, "local_status": "archived"}]}""",
            ),
        )

        repeat(2) {
            unsent.drain(testSignIn())
            fullSync(snapshot)
        }

        assertEquals(setOf("3"), cache.loadIgnoredAssignments())
        assertEquals(setOf("3"), state.ignoredAssignmentIds.value)
        assertEquals("nothing changed", written, cache.assignmentMarksVersion.value)
        assertEquals(emptyList<AssignmentSyncConflict>(), state.conflicts.value)
        assertEquals(emptyList<Pair<Int, String>>(), sent)
    }
}
