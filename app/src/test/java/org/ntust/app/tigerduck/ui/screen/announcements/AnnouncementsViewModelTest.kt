package org.ntust.app.tigerduck.ui.screen.announcements

import android.app.Application
import android.content.Context
import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.setMain
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.auth.AuthTokenManager
import org.ntust.app.tigerduck.auth.session.SignOutReason
import org.ntust.app.tigerduck.data.BulletinReadStateStore
import org.ntust.app.tigerduck.data.BulletinRepository
import org.ntust.app.tigerduck.data.cache.BulletinCache
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.V3TokenStore
import org.ntust.app.tigerduck.mail.MainDispatcherRule
import org.ntust.app.tigerduck.network.BulletinApiClient
import org.ntust.app.tigerduck.network.model.BulletinSummary
import org.ntust.app.tigerduck.ui.screen.announcements.AnnouncementsViewModel.LoadState
import org.ntust.app.tigerduck.util.AppReturns
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * The bulletin list and the feed's session: the Play build signed out asks nothing and says to
 * sign in, and loads once signed in; F-Droid reads without one until the backend refuses that,
 * and then says the feed is not available on F-Droid.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class AnnouncementsViewModelTest {

    @get:Rule val main = MainDispatcherRule()

    private val context = RuntimeEnvironment.getApplication()
    private val prefs = AppPreferences(context).apply { announcementApiBaseUrlOverride = "http://127.0.0.1:9/v3" }
    private val cache = BulletinCache(context)
    private val sessions = testSessions(context)
    private val signedIn = MutableStateFlow(false).also(sessions.school::signedInFrom)
    private val tokens = V3TokenStore(context.getSharedPreferences("v3-tokens-feed-session", Context.MODE_PRIVATE))

    /** The status the list read answers with; the taxonomy is never answered, as the page allows. */
    @Volatile private var listStatus = 200

    /** Holds each list answer until opened, when set. */
    @Volatile private var listGate: CountDownLatch? = null

    /** The IO thread the list read last ran on. */
    @Volatile private var listThread: Thread? = null

    /** Each list read, with the Authorization it carried. */
    private val listReads = CopyOnWriteArrayList<String?>()
    private val listAnswers = AtomicInteger()
    private val requests = CopyOnWriteArrayList<String>()

    private val client = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val request = chain.request()
            requests += request.url.encodedPath
            val list = request.url.encodedPath.endsWith("/bulletins")
            if (list) listReads += request.header("Authorization")
            if (list) { listThread = Thread.currentThread(); listGate?.await(5, TimeUnit.SECONDS) }
            if (list) listAnswers.incrementAndGet()
            val code = if (list) listStatus else 503
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("")
                .body((if (code == 200) LIST else """{"error":"missing_bearer_token"}""").toResponseBody("application/json".toMediaType()))
                .build()
        }
        .build()

    private fun viewModel(feedsNeedSession: Boolean): AnnouncementsViewModel {
        val api = BulletinApiClient(client, prefs, AuthTokenManager(tokens, client, prefs, "device-1"), feedsNeedSession)
        return AnnouncementsViewModel(
            SavedStateHandle(), api, cache, BulletinRepository(), BulletinReadStateStore(context),
            sessions, AppReturns(now = { 0L }, register = {}),
        )
    }

    /** What the app does at a sign-in: the session's pair stored, the state moved and told. */
    private fun signIn() {
        tokens.save("access-1", "refresh-1", Long.MAX_VALUE)
        signedIn.value = true
        sessions.schoolChanged(signedIn = true, reason = SignOutReason.SCHOOL)
    }

    /** Whether [thread] is parked and past every call and this app's code: idle, done with what it ran. */
    private fun idle(thread: Thread?) = thread != null &&
        thread.state in setOf(Thread.State.WAITING, Thread.State.TIMED_WAITING) &&
        thread.stackTrace.none { it.className.startsWith("okhttp3") || it.className.startsWith("org.ntust") }

    /** The list's IO runs on real threads, so this waits for it rather than for a test clock. */
    private fun eventually(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "never: $what" }
            Thread.sleep(10)
        }
    }

    private fun settled(vm: AnnouncementsViewModel) = vm.state.value.loadState.let { it != LoadState.Idle && it != LoadState.Loading }

    @Test
    fun `signed out, the Play build asks nothing and the list says to sign in`() {
        // A list a 4.1.x build read without a session is not shown either.
        runBlocking { cache.save(listOf(bulletin(1))) }
        val vm = viewModel(feedsNeedSession = true)

        vm.load()
        eventually("the page settles") { settled(vm) }
        vm.refresh()

        assertEquals(LoadState.SignedOut, vm.state.value.loadState)
        assertEquals(emptyList<BulletinSummary>(), vm.state.value.displayed)
        assertEquals(BulletinPlaceholder.SIGNED_OUT, placeholderOf(vm))
        assertTrue("no filter shows", vm.state.value.feedClosed)
        assertEquals(emptyList<String>(), requests)
    }

    @Test
    fun `a sign-in loads the list, with the session`() {
        val vm = viewModel(feedsNeedSession = true)
        vm.load()
        eventually("the page settles") { settled(vm) }

        signIn()
        eventually("the list loads") { vm.state.value.loadState == LoadState.Loaded }

        assertEquals(listOf(2, 1), vm.state.value.displayed.map { it.id })
        assertEquals(listOf<String?>("Bearer access-1"), listReads)
    }

    @Test
    fun `a refresh after the sign-in loads too`() {
        val vm = viewModel(feedsNeedSession = true)
        vm.refresh()
        assertEquals(LoadState.SignedOut, vm.state.value.loadState)

        tokens.save("access-1", "refresh-1", Long.MAX_VALUE)
        signedIn.value = true
        vm.refresh()
        eventually("the list loads") { vm.state.value.loadState == LoadState.Loaded }

        assertEquals(listOf<String?>("Bearer access-1"), listReads)
    }

    @Test
    fun `a sign-out while the list is up says to sign in`() {
        signIn()
        val vm = viewModel(feedsNeedSession = true)
        vm.load()
        eventually("the list loads") { vm.state.value.loadState == LoadState.Loaded }

        signedIn.value = false
        sessions.schoolChanged(signedIn = false, reason = SignOutReason.SCHOOL)

        assertEquals(LoadState.SignedOut, vm.state.value.loadState)
        assertEquals(emptyList<BulletinSummary>(), vm.state.value.displayed)
    }

    /**
     * A sign-out the page has not heard of yet: the sign-in ended, the bulletins let go of and the
     * state moved, as [org.ntust.app.tigerduck.auth.AuthService.logout] does, the event still to come.
     */
    private fun signOutUnheard() {
        signedIn.value = false
        sessions.school.signIns.end()
        runBlocking { cache.clear() }
        sessions.school.open()
    }

    @Test
    fun `a list read that lands after a sign-out still says to sign in`() {
        signIn()
        listGate = CountDownLatch(1)
        val vm = viewModel(feedsNeedSession = true)
        vm.load()
        eventually("the list is asked for") { listReads.size == 1 }

        signOutUnheard()
        listGate!!.countDown()
        eventually("the read lands") { vm.state.value.loadState != LoadState.Loading }

        assertEquals(LoadState.SignedOut, vm.state.value.loadState)
    }

    @Test
    fun `a read the sign-out let go of fails without covering the prompt to sign in`() {
        // Main as Android's: the failure waits there for its turn, after the sign-out's cancel, and
        // is thrown all the same. An unconfined Main runs it at once, and drops it for the cancel.
        val main = StandardTestDispatcher().also(Dispatchers::setMain)
        signIn()
        listGate = CountDownLatch(1)
        val vm = viewModel(feedsNeedSession = true)
        vm.load()
        eventually("the list is asked for") { main.scheduler.runCurrent(); listReads.size == 1 }

        signOutUnheard()
        sessions.schoolChanged(signedIn = false, reason = SignOutReason.SCHOOL)
        main.scheduler.runCurrent()
        assertEquals(LoadState.SignedOut, vm.state.value.loadState)
        listStatus = 503
        listGate!!.countDown()
        eventually("the read is answered") { listAnswers.get() == 1 }
        // Its IO thread hands the failure to Main as it ends the read, then parks, idle.
        eventually("the read's IO thread is idle") { idle(listThread) }
        main.scheduler.runCurrent()

        assertEquals(LoadState.SignedOut, vm.state.value.loadState)
    }

    @Test
    fun `a sign-out and a sign-in heard late load the next sign-in's list`() {
        signIn()
        val vm = viewModel(feedsNeedSession = true)
        vm.load()
        eventually("the list loads") { vm.state.value.loadState == LoadState.Loaded }

        signOutUnheard()
        signedIn.value = true
        sessions.schoolChanged(signedIn = false, reason = SignOutReason.SCHOOL)
        sessions.schoolChanged(signedIn = true, reason = SignOutReason.SCHOOL)
        eventually("the list is asked for again") { listReads.size == 2 }
        eventually("the list loads") { vm.state.value.loadState == LoadState.Loaded }
    }

    @Test
    fun `signed in without a session to be had is a failure, not signed out`() {
        signedIn.value = true
        val vm = viewModel(feedsNeedSession = true)

        vm.load()
        eventually("the page settles") { settled(vm) }

        assertEquals(LoadState.Failed::class, vm.state.value.loadState::class)
        assertEquals(emptyList<String?>(), listReads)
    }

    @Test
    fun `F-Droid reads the list signed out, without a session`() {
        val vm = viewModel(feedsNeedSession = false)

        vm.load()
        eventually("the list loads") { vm.state.value.loadState == LoadState.Loaded }

        assertEquals(listOf(2, 1), vm.state.value.displayed.map { it.id })
        assertEquals(listOf<String?>(null), listReads)
    }

    @Test
    fun `F-Droid refused for want of a session says the feed is not available, and lets go of the list`() {
        listStatus = 401
        runBlocking {
            cache.save(listOf(bulletin(1), bulletin(2)))
            cache.saveFetchedAt(1_000L)
        }
        val vm = viewModel(feedsNeedSession = false)

        vm.load()
        eventually("the page settles") { settled(vm) }

        assertEquals(LoadState.Unavailable, vm.state.value.loadState)
        assertEquals(emptyList<BulletinSummary>(), vm.state.value.displayed)
        assertTrue("no filter shows", vm.state.value.feedClosed)
        assertEquals(0L, vm.state.value.syncedAtMs)
        assertEquals(BulletinPlaceholder.UNAVAILABLE, placeholderOf(vm))
        // The next visit does not paint the old list first.
        assertEquals(emptyList<BulletinSummary>(), runBlocking { cache.load() })
        assertEquals(0L, runBlocking { cache.loadFetchedAt() })
    }

    @Test
    fun `F-Droid's list loads again once the backend answers it again`() {
        listStatus = 401
        val vm = viewModel(feedsNeedSession = false)
        vm.load()
        eventually("the page settles") { settled(vm) }

        listStatus = 200
        vm.load()
        eventually("the list loads") { vm.state.value.loadState == LoadState.Loaded }

        assertEquals(listOf(2, 1), vm.state.value.displayed.map { it.id })
    }

    private fun placeholderOf(vm: AnnouncementsViewModel) = vm.state.value.let {
        bulletinPlaceholder(it.items.isNotEmpty(), it.displayed.isNotEmpty(), it.loadState)
    }

    private fun bulletin(id: Int) = BulletinSummary(
        id = id, externalId = "e$id", title = "Bulletin $id", titleClean = null, canonicalOrg = null,
        importance = null, summary = null, sourceUrl = null, postedAt = "2026-10-0${id}T00:00:00Z",
    )

    private companion object {
        val LIST = """
            {"items":[
              {"id":1,"external_id":"e1","title":"Bulletin 1","posted_at":"2026-10-01T00:00:00Z"},
              {"id":2,"external_id":"e2","title":"Bulletin 2","posted_at":"2026-10-02T00:00:00Z"}
            ],"next_cursor":null}
        """.trimIndent()
    }
}
