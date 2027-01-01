package org.ntust.app.tigerduck.demo

import android.app.Application
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.academic.AcademicCalendarStore
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.clubs.CountedClubStores
import org.ntust.app.tigerduck.clubs.FakeClubServer
import org.ntust.app.tigerduck.coursechanges.CourseChangeStore
import org.ntust.app.tigerduck.data.cache.BulletinCache
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.cache.PortalLinksCache
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.debug.DebugFixtureStore
import org.ntust.app.tigerduck.inbox.quietInbox
import org.ntust.app.tigerduck.penpal.playPenPalGate
import org.ntust.app.tigerduck.penpal.quietPenPalLink
import org.ntust.app.tigerduck.penpal.quietPenPalRefresh
import org.ntust.app.tigerduck.penpal.quietPenPalRequests
import org.ntust.app.tigerduck.util.bare
import org.ntust.app.tigerduck.util.set
import org.ntust.app.tigerduck.util.testSession
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * The demo account's clubs at the app's start: AppState writes the demo data again on each start
 * while it is signed in, on the main thread (`reapply`). The directory and the feed it shows the
 * file's clubs in are built on the stores' own thread ([org.ntust.app.tigerduck.clubs.ClubStores]),
 * not on the thread the start runs on.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class DemoClubStoresTest {

    private val context = RuntimeEnvironment.getApplication()
    private val counted = CountedClubStores(context, FakeClubServer())

    @After
    fun tearDown() = counted.close()

    private fun demo(): DemoAccount {
        val prefs = AppPreferences(context)
        val sessions = bare<AccountSessions>().also { it.set("school", testSession(demo = true)) }
        val store = ImportedClassTableStore({ File(context.filesDir, "imported.json") }, { null }, Dispatchers.Unconfined)
        return DemoAccount(
            context, DebugFixtureStore(context), DataCache(context, AcademicCalendarStore(context, OkHttpClient(), prefs)),
            BulletinCache(context), prefs, store, sessions,
            dagger.Lazy { CourseChangeStore(context.getSharedPreferences("course_changes", 0), OkHttpClient(), { "" }, { true }) },
            counted.directory, counted.stores, PortalLinksCache(context), dagger.Lazy { quietPenPalRefresh(store) }, playPenPalGate(),
            dagger.Lazy { quietPenPalRequests(context) }, dagger.Lazy { quietPenPalLink(context) },
            { quietInbox(context) },
        )
    }

    @Test
    fun `the demo's start shows its clubs from stores built off the thread it runs on`() = runBlocking {
        demo().reapply()

        assertEquals(setOf("directory on club-io", "feed on club-io"), counted.built.toSet())
        assertTrue("the file's clubs are shown", counted.directory.get().state.value.clubs.isNotEmpty())
    }
}
