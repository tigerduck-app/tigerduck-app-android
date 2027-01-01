package org.ntust.app.tigerduck.auth.session

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.academic.AcademicCalendarStore
import org.ntust.app.tigerduck.auth.InMemoryStoredPasswordLatch
import org.ntust.app.tigerduck.clubs.ClubActivities
import org.ntust.app.tigerduck.clubs.ClubApiClient
import org.ntust.app.tigerduck.clubs.ClubSubscriptions
import org.ntust.app.tigerduck.coursechanges.CourseChangeStore
import org.ntust.app.tigerduck.crash.CrashReports
import org.ntust.app.tigerduck.crash.testCrashReports
import org.ntust.app.tigerduck.data.BulletinReadStateStore
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.data.sharing.ImportedClassTables
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.demo.DemoPenPals
import org.ntust.app.tigerduck.evaluation.EvaluationMemory
import org.ntust.app.tigerduck.inbox.InboxStore
import org.ntust.app.tigerduck.inbox.quietInbox
import org.ntust.app.tigerduck.penpal.PenPalAllows
import org.ntust.app.tigerduck.penpal.PenPalAssignment
import org.ntust.app.tigerduck.penpal.PenPalLinkStore
import org.ntust.app.tigerduck.penpal.PenPalPreferences
import org.ntust.app.tigerduck.penpal.PenPalRecord
import org.ntust.app.tigerduck.penpal.PenPalRefresh
import org.ntust.app.tigerduck.penpal.PenPalRequestStore
import org.ntust.app.tigerduck.penpal.PenPalsPageOrder
import org.ntust.app.tigerduck.penpal.quietPenPalLink
import org.ntust.app.tigerduck.penpal.quietPenPalRefresh
import org.ntust.app.tigerduck.penpal.quietPenPalRequests
import org.ntust.app.tigerduck.sync.outbox.Outbox
import org.ntust.app.tigerduck.util.JvmContext
import java.io.File
import java.time.Instant

/**
 * The school's stores, as its sign-out lists them: built only when a list is read, so a store
 * nothing has used this process is cleared all the same, and none is built with the plan.
 */
class SchoolStoresTest {

    private val context = JvmContext()
    private val prefs = AppPreferences(context)
    private val built = mutableListOf<String>()
    private val imported = ImportedClassTableStore({ File(context.filesDir, "imported.json") }, { null }, Dispatchers.Unconfined)
    private val penPalRefresh = quietPenPalRefresh(imported, PenPalPreferences(context, imported, DemoPenPals()))
    private val courseChanges = CourseChangeStore(context.getSharedPreferences("course_changes", 0), OkHttpClient(), { "https://api.example.test/v4" }, { true })

    private fun <T : Any> counted(name: String, make: () -> T) = dagger.Lazy {
        built += name
        make()
    }

    private fun stores() = SchoolStores(
        counted("read state") { BulletinReadStateStore(context) },
        counted("preferences") { prefs },
        counted("latch") { InMemoryStoredPasswordLatch() },
        counted("clubs") { ClubSubscriptions(context) },
        counted("club feed") { ClubActivities(context, ClubApiClient(OkHttpClient())) },
        counted("course changes") { courseChanges },
        counted("pen pals") { PenPalPreferences(context, imported, DemoPenPals()) },
        counted("pen pal reads") { penPalRefresh },
        counted("imported") { imported },
        counted("outbox") { Outbox(emptySet()) },
        counted("cache") { DataCache(context, AcademicCalendarStore(context, OkHttpClient(), prefs)) },
        counted("crash reports") { testCrashReports(context) },
        counted("course evaluations") { EvaluationMemory(context) },
        counted("pen pals page") { PenPalsPageOrder(context, DemoPenPals()) },
        counted("pen pal requests") { quietPenPalRequests(context) },
        counted("pen pal link") { quietPenPalLink(context) },
        counted("inbox") { quietInbox(context) },
    )

    @Test
    fun `no store is built until a sign-out reads its list`() {
        val stores = stores()
        assertEquals(emptyList<String>(), built)

        stores.atOnce
        assertEquals(
            listOf(
                "read state", "preferences", "latch", "clubs", "club feed", "course changes", "pen pals", "pen pal reads", "crash reports",
                "course evaluations", "pen pals page", "pen pal requests", "pen pal link", "inbox",
            ),
            built,
        )
        stores.late
        assertEquals(
            listOf(
                "read state", "preferences", "latch", "clubs", "club feed", "course changes", "pen pals", "pen pal reads", "crash reports",
                "course evaluations", "pen pals page", "pen pal requests", "pen pal link", "inbox", "imported", "outbox", "cache",
            ),
            built,
        )
    }

    @Test
    fun `each list holds the school's stores in the order its sign-out clears them`() {
        assertEquals(
            listOf(
                BulletinReadStateStore::class, AppPreferences::class, InMemoryStoredPasswordLatch::class,
                ClubSubscriptions::class, ClubActivities::class, CourseChangeStore::class, PenPalPreferences::class,
                PenPalRefresh::class, CrashReports::class, EvaluationMemory::class, PenPalsPageOrder::class,
                PenPalRequestStore::class, PenPalLinkStore::class, InboxStore::class,
            ),
            stores().atOnce.map { it::class },
        )
        assertEquals(listOf(ImportedClassTableStore::class, Outbox::class, DataCache::class), stores().late.map { it::class })
    }

    @Test
    fun `the school's sign-out clears the club subscriptions, their unsent mark and the club feed`() {
        val signIn = org.ntust.app.tigerduck.util.testSignIn()
        ClubSubscriptions(context).subscribe(9001, signIn)
        context.getSharedPreferences("club_activities", 0).edit().putString("payload", "{}").putString("etag", "\"v1\"").apply()
        context.getSharedPreferences("club_directory", 0).edit().putString("payload", "{}").apply()

        stores().atOnce.forEach { it.forgetAccount() }

        assertEquals(emptyMap<String, Any?>(), context.getSharedPreferences("club_subscriptions", 0).all)
        assertEquals(emptyMap<String, Any?>(), context.getSharedPreferences("club_activities", 0).all)
        // The directory is the school's public list, the device's as on iOS.
        assertEquals("{}", context.getSharedPreferences("club_directory", 0).getString("payload", null))
    }

    @Test
    fun `the school's sign-out drops the course changes of the account's courses`() {
        courseChanges.replaceFeed("""{"term":"1151","changes":[]}""")
        assertTrue(context.getSharedPreferences("course_changes", 0).all.isNotEmpty())

        stores().atOnce.forEach { it.forgetAccount() }

        assertEquals(emptyMap<String, Any?>(), context.getSharedPreferences("course_changes", 0).all)
    }

    @Test
    fun `the school's sign-out drops the pen pals' document and its unsent mark`() {
        PenPalPreferences(context, imported, DemoPenPals()).setOwnNickname("我", org.ntust.app.tigerduck.util.testSignIn())
        assertEquals(setOf("document", "unsent"), context.getSharedPreferences("pen_pals", 0).all.keys)

        stores().atOnce.forEach { it.forgetAccount() }

        assertEquals(emptyMap<String, Any?>(), context.getSharedPreferences("pen_pals", 0).all)
    }

    @Test
    fun `the school's sign-out drops the pen pals' assignments held in memory`() {
        val assignment = PenPalAssignment(4411, "1151", "CS1010001", "HW 3", null, null, "Read chapter 5.", done = false)
        penPalRefresh.show(listOf(assignment), "0b6f2b0e-52c7-4b0c-9e0f-6a1f4c1d2e3f")

        stores().atOnce.forEach { it.forgetAccount() }

        assertEquals(emptyMap<String, PenPalRefresh.HeldAssignments>(), penPalRefresh.assignments.value)
    }

    @Test
    fun `the school's late list drops the pen pals and the pen pal list's ETag with the imported class tables`() = runBlocking {
        val allows = PenPalAllows(latestClassTable = true, pastClassTables = true, clubs = false, assignments = false)
        val lin = ImportedPerson(
            id = "6f1c2d1e-0b8a-4a57-9a8e-3c1f0e2d4b51", studentId = "B11300001", nickname = "Lin",
            importedAt = Instant.ofEpochMilli(1_791_900_000_500), sharedAt = null, terms = emptyList(),
            penPal = PenPalRecord(name = "Lin", pairedAt = Instant.ofEpochMilli(1_791_000_000_123), allowsMe = allows, iAllow = allows),
        )
        imported.update(org.ntust.app.tigerduck.util.testSignIn(), ImportedClassTableStore.ETagChange.Set("W/\"7\"")) { listOf(lin) }
        assertTrue(imported.load().hasPenPals)

        stores().late.forEach { it.forgetAccount() }

        assertEquals(ImportedClassTables(), imported.tables.value)
        val relaunched = ImportedClassTableStore({ File(context.filesDir, "imported.json") }, { null }, Dispatchers.Unconfined).load()
        assertEquals(ImportedClassTables(), relaunched)
    }

    @Test
    fun `the outbox is on the school's late list, before DataCache`() {
        val late = stores().late.map { it::class }

        assertTrue(Outbox::class in late)
        assertTrue("its memory goes while the queue files are still there", late.indexOf(Outbox::class) < late.indexOf(DataCache::class))
    }
}
