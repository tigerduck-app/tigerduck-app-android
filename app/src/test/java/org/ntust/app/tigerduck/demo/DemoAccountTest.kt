package org.ntust.app.tigerduck.demo

import android.app.Application
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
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
import org.ntust.app.tigerduck.data.preferences.AppLanguageManager
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.debug.DebugFixtureStore
import org.ntust.app.tigerduck.inbox.quietInbox
import org.ntust.app.tigerduck.penpal.playPenPalGate
import org.ntust.app.tigerduck.penpal.quietPenPalLink
import org.ntust.app.tigerduck.penpal.quietPenPalRefresh
import org.ntust.app.tigerduck.penpal.quietPenPalRequests
import org.ntust.app.tigerduck.ui.component.ServerStatusTracker
import org.ntust.app.tigerduck.ui.screen.announcements.testSessions
import org.ntust.app.tigerduck.ui.screen.classtable.CourseNameOverrides
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The demo account's data, written from the bundled `demo.json` into the caches the real fetches
 * fill, at the demo sign-in and again at each start ([DemoAccount.reapply]), as the app's pages,
 * its widgets and its watch read them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class DemoAccountTest {

    private val context: Application = RuntimeEnvironment.getApplication()
    private val prefs = AppPreferences(context)
    private val sessions = testSessions(context)
    private val dataCache = DataCache(context, AcademicCalendarStore(context, OkHttpClient(), prefs))

    private fun prefs(name: String) = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    private val directory by lazy {
        ClubDirectory(prefs("club_directory"), ClubApiClient(OkHttpClient()), { false }, emptyFlow(), CoroutineScope(Dispatchers.Unconfined))
    }

    private val store = ImportedClassTableStore({ ImportedClassTableStore.fileIn(context) }, { null }, Dispatchers.Unconfined)

    private val demo = DemoAccount(
        context, DebugFixtureStore(context), dataCache, BulletinCache(context), prefs,
        store,
        sessions,
        courseChanges = { CourseChangeStore(prefs("course_changes"), OkHttpClient(), { "http://127.0.0.1:9/" }, { true }) },
        clubDirectory = { directory },
        clubStores = ClubStores(
            { ClubSubscriptions(prefs("club_subscriptions")) },
            { ClubActivities(prefs("club_activities"), ClubApiClient(OkHttpClient())) },
            { directory },
            Dispatchers.Unconfined,
        ),
        portalLinks = PortalLinksCache(context),
        penPals = { quietPenPalRefresh(store) },
        penPalGate = playPenPalGate(),
        penPalRequests = { quietPenPalRequests(context) },
        penPalLink = { quietPenPalLink(context) },
        inbox = { quietInbox(context) },
    )

    @After
    fun leaveTheDemo() = ServerStatusTracker.exitDemoMode()

    /**
     * The class table reads a rename from the names file, the widgets and the watch from the cached
     * courses, which every write of them stamps the names onto; the demo's rewrite at each start too.
     */
    @OptIn(StartsAccountWork::class)
    @Test
    fun `a rename stays on the cached courses the widgets read, past the next start`() = runBlocking {
        val signIn = demo.enter(sessions.school.current)!!
        val renamed = dataCache.loadCourses().first().courseNo
        val locale = AppLanguageManager.resolvedCourseApiLanguage(prefs.appLanguage)
        // As the class table keeps a rename: on the cached courses, then in the names file.
        val names = dataCache.updateCourseCustomNames(signIn) { CourseNameOverrides.withOverride(it, renamed, locale, "Art Studio Renamed") }
        dataCache.saveCourses(CourseNameOverrides.resolve(dataCache.loadCourses(), names, locale), signIn)

        demo.reapply()

        val courses = dataCache.loadCourses()
        assertEquals("Art Studio Renamed", courses.single { it.courseNo == renamed }.customCourseName)
        assertEquals(listOf(null), courses.filter { it.courseNo != renamed }.map { it.customCourseName }.distinct())
    }

    /** As the iPhone's: the page reads its body from there, as demo mode refuses the fetch of one. */
    @OptIn(StartsAccountWork::class)
    @Test
    fun `each of the demo's bulletins is kept with its summary for a body`() = runBlocking {
        demo.enter(sessions.school.current)!!

        val cache = BulletinCache(context)
        val rows = cache.load()
        assertTrue(rows.isNotEmpty())
        for (row in rows) {
            val detail = cache.loadDetail(row.id)
            assertEquals(row, detail?.toSummary())
            assertTrue(row.title, !row.summary.isNullOrBlank())
            assertEquals(row.summary, detail?.bodyMd)
        }

        // Gone with the list at the sign-out, whose clear this is.
        cache.clear()
        assertEquals(List(rows.size) { null }, rows.map { cache.loadDetail(it.id) })
    }

    /**
     * The Information System lists the portal's services from the last scrape kept for the student
     * signed in, on the page in the app's language and the other page for a search in its language;
     * the demo's refused scrape keeps what is there, as with no network.
     */
    @OptIn(StartsAccountWork::class)
    @Test
    fun `the Information System lists the demo's services on both of the portal's pages`() = runBlocking {
        demo.enter(sessions.school.current)!!
        // As the sign-in stores the student ID; not printed.
        val studentId = com.google.gson.JsonParser.parseString(DemoDates.read(context)).asJsonObject
            .get("studentId").asString.trim().uppercase()

        val portal = PortalLinksCache(context)
        val zh = portal.load("zh", studentId)?.links.orEmpty()
        val en = portal.load("en", studentId)?.links.orEmpty()

        assertTrue("the Chinese page lists services", zh.isNotEmpty())
        assertEquals("each service is on both pages", zh.size, en.size)
    }
}
