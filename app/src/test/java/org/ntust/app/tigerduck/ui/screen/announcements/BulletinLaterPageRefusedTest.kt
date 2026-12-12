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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * F-Droid's list when the backend starts asking every reader for a session while it is being read:
 * a later page refused, whether the walk through older pages asked for it or a scroll did, closes
 * the feed as the first page's refusal does -- the rows and the copy on the disk go, and nothing is
 * asked again -- rather than leaving the list as it was with a page that is refused on every scroll.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class BulletinLaterPageRefusedTest {

    @get:Rule val main = MainDispatcherRule()

    private val context = RuntimeEnvironment.getApplication()
    private val prefs = AppPreferences(context).apply { announcementApiBaseUrlOverride = "http://127.0.0.1:9/v3" }
    private val cache = BulletinCache(context)
    private val repository = BulletinRepository()
    private val sessions = testSessions(context).also { it.school.signedInFrom(MutableStateFlow(false)) }

    /** Each read of the list's pages; the first answers, and every later one with [laterPages]. */
    private val listReads = AtomicInteger()

    /** What a page behind the first answers: refused for want of a session, unless set otherwise. */
    @Volatile private var laterPages = 401

    /** Holds each answer to a page behind the first until opened, when set; counts those answered. */
    @Volatile private var laterGate: CountDownLatch? = null
    private val laterAnswers = AtomicInteger()

    /** The IO thread a page behind the first was last read on. */
    @Volatile private var laterThread: Thread? = null

    /** When set, the first read of the first page is held on it, then refused; every other one answers. */
    @Volatile private var firstReadGate: CountDownLatch? = null
    private val firstPageReads = AtomicInteger()

    private val client = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val request = chain.request()
            val list = request.url.encodedPath.endsWith("/bulletins")
            if (list) listReads.incrementAndGet()
            val later = list && request.url.queryParameter("cursor") != null
            if (later) { laterThread = Thread.currentThread(); laterGate?.await(5, TimeUnit.SECONDS); laterAnswers.incrementAndGet() }
            val heldFirst = list && !later && firstReadGate != null && firstPageReads.incrementAndGet() == 1
            if (heldFirst) { laterThread = Thread.currentThread(); firstReadGate?.await(5, TimeUnit.SECONDS); laterAnswers.incrementAndGet() }
            val code = when {
                !list -> 503
                heldFirst -> 401
                !later -> 200
                else -> laterPages
            }
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("")
                .body((if (code == 200) PAGE1 else """{"error":"missing_bearer_token"}""").toResponseBody("application/json".toMediaType()))
                .build()
        }
        .build()

    private fun viewModel(): AnnouncementsViewModel {
        val tokens = V3TokenStore(context.getSharedPreferences("v3-tokens-later-page", Context.MODE_PRIVATE))
        val api = BulletinApiClient(client, prefs, AuthTokenManager(tokens, client, prefs, "device-1"), feedsNeedSession = false)
        return AnnouncementsViewModel(
            SavedStateHandle(), api, cache, repository, BulletinReadStateStore(context),
            sessions, AppReturns(now = { 0L }, register = {}),
        )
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

    /** The first page in, on screen and on the disk, the walk through older pages waiting on the test clock. */
    private fun firstPageIn(): AnnouncementsViewModel {
        val vm = viewModel()
        vm.load()
        eventually("the first page lands") { vm.state.value.loadState == LoadState.Loaded }
        eventually("the first page is saved") {
            repository.listSession(false) != null && runBlocking { cache.load() }.isNotEmpty()
        }
        assertEquals(listOf(2), vm.state.value.displayed.map { it.id })
        return vm
    }

    private fun assertClosed(vm: AnnouncementsViewModel) {
        assertEquals(emptyList<BulletinSummary>(), vm.state.value.items)
        assertTrue("no filter shows", vm.state.value.feedClosed)
        assertEquals(false, vm.state.value.isPaginating)
        // The next visit does not paint the old list first.
        assertEquals(emptyList<BulletinSummary>(), runBlocking { cache.load() })
        assertEquals(0L, runBlocking { cache.loadFetchedAt() })
    }

    @Test
    fun `an older page the walk is refused closes the feed`() {
        val vm = firstPageIn()

        eventually("the older page is refused") {
            main.dispatcher.scheduler.advanceUntilIdle()
            vm.state.value.loadState == LoadState.Unavailable
        }

        eventually("the copy on the disk goes") { runBlocking { cache.load() }.isEmpty() }
        assertClosed(vm)
        assertEquals(2, listReads.get())
    }

    @Test
    fun `an older page a scroll is refused closes the feed, and scrolling asks no more`() {
        val vm = firstPageIn()

        vm.loadMoreIfNeeded(lastVisibleId = 2)
        eventually("the older page is refused") { vm.state.value.loadState == LoadState.Unavailable }

        eventually("the copy on the disk goes") { runBlocking { cache.load() }.isEmpty() }
        assertClosed(vm)
        vm.loadMoreIfNeeded(lastVisibleId = 2)
        Thread.sleep(100)
        assertEquals(2, listReads.get())
    }

    @Test
    fun `a scroll while the refused walk clears the disk finds the feed already closed`() {
        val vm = firstPageIn()
        // The list's lock held, so the refusal's clear of the disk waits.
        val held = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holder = thread {
            runBlocking { cache.saveIf(emptyList(), 1L) { held.countDown(); release.await(5, TimeUnit.SECONDS); false } }
        }
        held.await(5, TimeUnit.SECONDS)
        eventually("the older page is refused") {
            main.dispatcher.scheduler.advanceUntilIdle()
            listReads.get() == 2
        }
        Thread.sleep(100)

        // Offline now: a scroll that asked for the refused page again would fail and keep the rows.
        laterPages = 503
        vm.loadMoreIfNeeded(lastVisibleId = 2)
        Thread.sleep(100)
        release.countDown()
        holder.join()

        eventually("the copy on the disk goes") { runBlocking { cache.load() }.isEmpty() }
        assertEquals(LoadState.Unavailable, vm.state.value.loadState)
        assertClosed(vm)
        assertEquals(2, listReads.get())
    }

    @Test
    fun `a refusal that lands after a refresh cancelled its page leaves the refreshed list`() {
        // Main as Android's: the cancelled page's refusal waits there for its turn, after the
        // refresh, and is thrown all the same. An unconfined Main runs it at once, and drops it.
        val main = StandardTestDispatcher().also(Dispatchers::setMain)
        val vm = viewModel()
        vm.load()
        eventually("the first page is in") {
            main.scheduler.runCurrent()
            vm.state.value.loadState == LoadState.Loaded && repository.listSession(false) != null
        }
        laterGate = CountDownLatch(1)
        vm.loadMoreIfNeeded(lastVisibleId = 2)
        eventually("the older page is asked for") { main.scheduler.runCurrent(); listReads.get() == 2 }

        // The pull cancels the scroll's page, and its first page lands while that one is still out.
        vm.refresh()
        eventually("the refresh lands") {
            main.scheduler.runCurrent()
            listReads.get() == 3 && vm.state.value.loadState == LoadState.Loaded
        }
        laterGate!!.countDown()
        eventually("the cancelled page is refused") { laterAnswers.get() == 1 }
        // Its IO thread hands the refusal to Main as it ends the read, then parks, idle.
        eventually("the read's IO thread is idle") { idle(laterThread) }
        repeat(5) { main.scheduler.runCurrent(); Thread.sleep(20) }

        assertEquals(LoadState.Loaded, vm.state.value.loadState)
        assertEquals(listOf(2), vm.state.value.displayed.map { it.id })
        assertEquals(listOf(2), runBlocking { cache.load() }.map { it.id })
    }

    @Test
    fun `a first page refused after a newer refresh landed leaves the refreshed list`() {
        val main = StandardTestDispatcher().also(Dispatchers::setMain)
        firstReadGate = CountDownLatch(1)
        val vm = viewModel()
        vm.load()
        eventually("the first page is asked for") { main.scheduler.runCurrent(); listReads.get() == 1 }

        vm.refresh()
        eventually("the newer refresh lands") {
            main.scheduler.runCurrent()
            vm.state.value.loadState == LoadState.Loaded && repository.listSession(false) != null
        }
        firstReadGate!!.countDown()
        eventually("the older read is refused") { laterAnswers.get() == 1 }
        eventually("the read's IO thread is idle") { idle(laterThread) }
        repeat(5) { main.scheduler.runCurrent(); Thread.sleep(20) }

        assertEquals(LoadState.Loaded, vm.state.value.loadState)
        assertEquals(listOf(2), vm.state.value.displayed.map { it.id })
        assertEquals(listOf(2), runBlocking { cache.load() }.map { it.id })
    }

    private companion object {
        const val PAGE1 = """{"items":[{"id":2,"external_id":"e2","title":"Newer","posted_at":"2026-10-02T00:00:00Z"}],"next_cursor":2}"""
    }
}
