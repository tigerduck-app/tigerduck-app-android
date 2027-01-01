package org.ntust.app.tigerduck.demo

import android.app.Application
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.academic.AcademicCalendarStore
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.clubs.ClubActivities
import org.ntust.app.tigerduck.clubs.ClubApiClient
import org.ntust.app.tigerduck.clubs.ClubDirectory
import org.ntust.app.tigerduck.clubs.ClubStores
import org.ntust.app.tigerduck.clubs.ClubSubscriptions
import org.ntust.app.tigerduck.coursechanges.CourseChangeStore
import org.ntust.app.tigerduck.data.cache.BulletinCache
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.cache.PortalLinksCache
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.debug.DebugFixtureStore
import org.ntust.app.tigerduck.inbox.quietInbox
import org.ntust.app.tigerduck.penpal.FakePenPalBackend
import org.ntust.app.tigerduck.penpal.PenPalAllows
import org.ntust.app.tigerduck.penpal.PenPalClub
import org.ntust.app.tigerduck.penpal.PenPalCodeModel
import org.ntust.app.tigerduck.penpal.PenPalGate
import org.ntust.app.tigerduck.penpal.PenPalLink
import org.ntust.app.tigerduck.penpal.PenPalPairingFailure
import org.ntust.app.tigerduck.penpal.PenPalRecord
import org.ntust.app.tigerduck.penpal.PenPalRefresh
import org.ntust.app.tigerduck.penpal.PenPalRequestModel
import org.ntust.app.tigerduck.penpal.PenPalVersions
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.sync.SyncCategory
import org.ntust.app.tigerduck.sync.SyncPolicy
import org.ntust.app.tigerduck.ui.component.ServerStatusTracker
import org.ntust.app.tigerduck.ui.screen.announcements.testSessions
import org.ntust.app.tigerduck.ui.screen.classtable.DisplayedTable
import org.ntust.app.tigerduck.ui.screen.classtable.shownTableOf
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant

/**
 * The demo account's pen pal (iOS DemoAccount.swift:32-37, 120-131 and DemoFixtureModels.swift:31-61):
 * added to the class table list at the demo sign-in, every switch on, drawn though TigerSync is
 * always off in the demo, and its assignments held in memory at each start. Nothing goes to the
 * backend, and pairing either way says the demo cannot.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class DemoPenPalTest {

    private val context: Application = RuntimeEnvironment.getApplication()
    private val prefs = AppPreferences(context)
    private val sessions = testSessions(context)
    private val dataCache = DataCache(context, AcademicCalendarStore(context, OkHttpClient(), prefs))

    private fun prefs(name: String) = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    private val demoPenPals = DemoPenPals(demoNow = { sessions.school.isDemo })

    /** TigerSync is always off in the demo; the master switch stored may still read on. */
    private var tigerSyncOn = false

    /** Whether the build has TigerSync, and so pen pals: Play's does, F-Droid's does not. */
    private var flavorSyncs = true

    private val gate = PenPalGate(
        { SyncPolicy(cloudSync = tigerSyncOn, flavorSyncs = flavorSyncs, switchedOn = SyncCategory.entries.toSet(), held = emptySet()) },
        demoPenPals::covers,
        demoPenPals::isSignedIn,
    )

    private val store = ImportedClassTableStore(
        { ImportedClassTableStore.fileIn(context) }, { null }, Dispatchers.Unconfined, pausesPenPals = gate::ownSyncPausesPenPalsNow,
    )

    /** Fails a test at any request: the demo sends none. */
    private val backend = FakePenPalBackend()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    /** The read loop of one process, which holds the assignments in memory alone. */
    private fun readLoop() = PenPalRefresh(
        store, { error("the demo's pen pal is never read") }, backend, gate, {}, Instant::now, scope,
    )

    private var refresh = readLoop()

    private val directory by lazy {
        ClubDirectory(prefs("club_directory"), ClubApiClient(OkHttpClient()), { false }, emptyFlow(), CoroutineScope(Dispatchers.Unconfined))
    }

    private val demo = DemoAccount(
        context, DebugFixtureStore(context), dataCache, BulletinCache(context), prefs, store, sessions,
        courseChanges = { CourseChangeStore(prefs("course_changes"), OkHttpClient(), { "http://127.0.0.1:9/" }, { true }) },
        clubDirectory = { directory },
        clubStores = ClubStores(
            { ClubSubscriptions(prefs("club_subscriptions")) },
            { ClubActivities(prefs("club_activities"), ClubApiClient(OkHttpClient())) },
            { directory },
            Dispatchers.Unconfined,
        ),
        portalLinks = PortalLinksCache(context),
        penPals = { refresh },
        penPalGate = gate,
        inbox = { quietInbox(context) },
    )

    @After
    fun leaveTheDemo() = ServerStatusTracker.exitDemoMode()

    /** The demo sign-in as the app makes it: the data first, then what only the sign-in adds. */
    @OptIn(StartsAccountWork::class)
    private suspend fun signedIn(): SignIn {
        val signIn = demo.enter(sessions.school.current)!!
        demo.signedIn(signIn)
        return signIn
    }

    private val semester get() = dataCache.currentSemesterCode()

    @Test
    fun `after the demo sign-in the list holds the pen pal, every switch on and nothing left to read`() = runBlocking {
        signedIn()

        val people = store.load().people
        val person = people.single { it.penPal != null }
        val record = person.penPal!!
        val all = PenPalAllows(liveClassTable = true, clubs = true, assignments = true)
        assertEquals(DemoPenPals.ID, person.id)
        assertEquals(all, record.allowsMe)
        assertEquals(all, record.iAllow)
        assertFalse(record.paused)
        assertEquals(PenPalVersions("demo", "demo", "demo"), record.listed)
        assertEquals("no read pending", PenPalRecord.Applied("demo", "demo"), record.applied)
        assertEquals(listOf(PenPalClub(93, "#4DD0E1")), record.clubs)
        assertEquals("named as a pen pal the list brings", person.defaultNickname, person.nickname)
        assertEquals("the classmate stays an imported class table", 1, people.count { it.penPal == null })
        assertEquals(emptyList<String>(), backend.requests)

        // Kept in the file like any other pen pal.
        val kept = ImportedClassTableStore({ ImportedClassTableStore.fileIn(context) }, { null }, Dispatchers.Unconfined)
            .load().people.single { it.id == DemoPenPals.ID }
        assertEquals(record, kept.penPal)
        assertEquals(person.terms.map { it.courseNos }, kept.terms.map { it.courseNos })
    }

    /** F-Droid has no pen pals, so its demo shows none; Play's keeps its own, which store review sees. */
    @Test
    fun `a build without pen pals adds no demo pen pal and holds none of its assignments`() = runBlocking {
        flavorSyncs = false

        signedIn()
        demo.reapply()

        val people = store.load().people
        assertTrue(people.none { it.penPal != null })
        assertEquals("the classmate is still imported", 1, people.size)
        assertTrue(refresh.assignments.value.isEmpty())
    }

    @Test
    fun `a second sign-in's add finds the pen pal there and adds no other`() = runBlocking {
        val signIn = signedIn()

        demo.signedIn(signIn)

        assertEquals(listOf(DemoPenPals.ID), store.load().people.filter { it.penPal != null }.map { it.id })
    }

    @Test
    fun `its class table is drawn with TigerSync off, in the pen pal's own colors`() = runBlocking {
        signedIn()

        val drawn = store.loadDrawn()
        val person = drawn.people.single { it.id == DemoPenPals.ID }
        val shown = shownTableOf(emptyList(), semester, listOf(semester), drawn.copy(shownPersonId = person.id), DisplayedTable(person.id, semester, 1), semester)

        assertEquals(person, shown.person)
        assertEquals(mapOf("CS3005301" to 0x4DB6AC, "CS3011301" to 0xF06292, "PE1018301" to 0x9575CD), shown.ownerColors)
        assertEquals(listOf("CS3005301", "CS3011301", "PE1018301"), shown.courses.map { it.courseNo })
        assertTrue("the colors are the owner's, as a read pen pal's", shown.courses.all { it.customColorHex == null })
        assertFalse("no course is left for the school to look up", person.lacksDetails(semester))
    }

    @OptIn(StartsAccountWork::class)
    @Test
    fun `its assignments are held in memory on its class table's term, again at each start`() = runBlocking {
        val signIn = signedIn()

        val held = refresh.assignments.value.getValue(DemoPenPals.ID)
        assertEquals(listOf(910001L, 910002L), held.items.map { it.id })
        assertTrue(held.items.all { it.semester == semester && !it.done && it.cutoffAt == null && it.dueAt != null })
        assertEquals(1, held.unfinished("CS3005301", semester).size)

        // A new process holds none until its start writes the demo again, on the term the pen pal's class table is on.
        refresh = readLoop()
        store.update(signIn) { people ->
            people.map { if (it.id == DemoPenPals.ID) it.copy(terms = it.terms.map { term -> term.copy(semester = "1142") }) else it }
        }
        assertEquals(emptyMap<String, PenPalRefresh.HeldAssignments>(), refresh.assignments.value)
        demo.reapply()

        val again = refresh.assignments.value.getValue(DemoPenPals.ID)
        assertEquals(listOf(910001L, 910002L), again.items.map { it.id })
        assertTrue(again.items.all { it.semester == "1142" })
        assertEquals(emptyList<String>(), backend.requests)
    }

    /** The demo's own check stands apart from TigerSync: with the master switch stored on, a read still asks nothing. */
    @Test
    fun `a read of the pen pals in the demo asks the backend nothing, even with TigerSync on`() = runBlocking {
        val signIn = signedIn()
        tigerSyncOn = true

        refresh.refresh(signIn)

        assertEquals(emptyList<String>(), backend.requests)
        assertEquals(listOf(910001L, 910002L), refresh.assignments.value.getValue(DemoPenPals.ID).items.map { it.id })
    }

    @Test
    fun `pairing either way says the demo cannot, and the code sheet shows the demo's link`() = runBlocking {
        val signIn = signedIn()

        assertEquals(PenPalPairingFailure.DEMO, gate.blocked(signIn, signedIn = true))
        val owner = PenPalCodeModel(signIn, null, backend, gate, refresh, demoPenPals, { true }, Instant::now, scope)
        owner.poll()
        assertEquals(PenPalLink.DEMO, owner.state.value.code?.link)
        val requester = PenPalRequestModel(backend, gate, refresh, scope) { true }
        requester.opened("0".repeat(26), signIn)
        assertEquals(PenPalRequestModel.Step.Failed(PenPalPairingFailure.DEMO), requester.step.value)
        assertEquals(emptyList<String>(), backend.requests)
    }
}
