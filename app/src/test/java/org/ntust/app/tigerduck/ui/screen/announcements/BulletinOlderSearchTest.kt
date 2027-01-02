package org.ntust.app.tigerduck.ui.screen.announcements

import android.app.Application
import android.content.Context
import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
import org.ntust.app.tigerduck.ui.screen.announcements.AnnouncementsViewModel.LoadState
import org.ntust.app.tigerduck.util.AppReturns
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * A search or a filter of the bulletins looks past the pages already loaded: older pages are asked
 * for while few match, each once however many letters are typed, up to a bound, and that nothing
 * matches is said only after them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class BulletinOlderSearchTest {

    @get:Rule val main = MainDispatcherRule()

    private val context = RuntimeEnvironment.getApplication()
    private val prefs = AppPreferences(context).apply { announcementApiBaseUrlOverride = "http://127.0.0.1:9/v3" }
    private val cache = BulletinCache(context)
    private val repository = BulletinRepository()
    private val readState = BulletinReadStateStore(context)
    private val sessions = testSessions(context).also { it.school.signedInFrom(MutableStateFlow(false)) }

    /** How many pages the feed has; a page's cursor is its number, the first's being none. */
    @Volatile private var pages = 40

    /** The bulletins of each page by its number: [PAGE_SIZE] of them, the last titled by the page. */
    @Volatile private var titleOf: (page: Int) -> String = { "Page $it" }

    /** The page that fails, or 0. */
    @Volatile private var failing = 0

    /** Holds the answer to a page behind the first until opened, when set. */
    @Volatile private var gate: CountDownLatch? = null

    /** Each page asked for, in order. */
    private val asked = CopyOnWriteArrayList<Int>()

    private val client = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val request = chain.request()
            val list = request.url.encodedPath.endsWith("/bulletins")
            val page = request.url.queryParameter("cursor")?.toInt() ?: 1
            if (list) asked += page
            if (list && page > 1) gate?.await(5, TimeUnit.SECONDS)
            val code = if (list && page != failing) 200 else 503
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("")
                .body((if (code == 200) pageJson(page) else "{}").toResponseBody("application/json".toMediaType()))
                .build()
        }
        .build()

    private fun pageJson(page: Int): String {
        val items = (1..PAGE_SIZE).joinToString(",") { n ->
            val id = (1000 - page) * PAGE_SIZE - n
            val title = if (n == PAGE_SIZE) titleOf(page) else "Bulletin"
            """{"id":$id,"external_id":"e$id","title":"$title","posted_at":"2026-10-02T00:00:00Z"}"""
        }
        return """{"items":[$items],"next_cursor":${if (page < pages) page + 1 else null}}"""
    }

    private fun viewModel(): AnnouncementsViewModel {
        val tokens = V3TokenStore(context.getSharedPreferences("v3-tokens-older-search", Context.MODE_PRIVATE))
        val api = BulletinApiClient(client, prefs, AuthTokenManager(tokens, client, prefs, "device-1"), feedsNeedSession = false)
        return AnnouncementsViewModel(
            SavedStateHandle(), api, cache, repository, readState,
            sessions, AppReturns(now = { 0L }, register = {}),
        )
    }

    /** The list's IO runs on real threads, its rests on the test clock: moves both on until [condition]. */
    private fun eventually(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "never: $what (asked $asked)" }
            main.dispatcher.scheduler.advanceUntilIdle()
            Thread.sleep(5)
        }
    }

    /** Nothing more is asked for: what was asked stays the same for a while. */
    private fun settles() = repeat(20) { main.dispatcher.scheduler.advanceUntilIdle(); Thread.sleep(10) }

    /** The list as a first visit leaves it: the first page and the five behind it. */
    private fun loaded(): AnnouncementsViewModel {
        val vm = viewModel()
        vm.load()
        eventually("the first pages land") { asked.size == 6 && repository.listSession(false)?.nextCursor == 7 }
        settles()
        assertEquals((1..6).toList(), asked)
        return vm
    }

    private fun AnnouncementsViewModel.titles() = state.value.displayed.map { it.title }

    @Test
    fun `a search finds a bulletin older than the pages loaded`() {
        pages = 12
        val vm = loaded()

        vm.setSearch("Page 9")
        assertEquals("looking, not done", BulletinPlaceholder.SEARCHING, bulletinPlaceholder(vm.state.value))
        eventually("it is found") { vm.titles() == listOf("Page 9") }
        eventually("the search ends") { !vm.state.value.isPaginating }

        settles()
        assertEquals("each page once", (1..12).toList(), asked)
    }

    @Test
    fun `a search with a screenful of matches asks for nothing`() {
        val vm = loaded()

        vm.setSearch("Bulletin")
        settles()

        assertEquals(6, asked.size)
        assertEquals(false, vm.state.value.isPaginating)
    }

    @Test
    fun `nothing matches is said once the bound was searched, and no more is asked`() {
        val vm = loaded()

        vm.setSearch("nowhere")
        eventually("the bound is reached") {
            val looking = vm.state.value.isPaginating
            if (looking) assertEquals(BulletinPlaceholder.SEARCHING, bulletinPlaceholder(vm.state.value))
            !looking
        }
        settles()

        assertEquals(BulletinPlaceholder.EMPTY, bulletinPlaceholder(vm.state.value))
        assertEquals((1..6 + OlderBulletins.SEARCH_PAGES).toList(), asked)
        assertEquals("the pages are kept", 27, repository.listSession(false)?.nextCursor)
    }

    @Test
    fun `typing on asks for no page twice, and waits for the typing to rest`() {
        pages = 12
        val vm = loaded()

        vm.setSearch("n")
        vm.setSearch("no")
        main.dispatcher.scheduler.advanceTimeBy(OlderBulletins.TYPING_REST_MS - 1)
        vm.setSearch("now")
        main.dispatcher.scheduler.advanceTimeBy(OlderBulletins.TYPING_REST_MS - 1)
        Thread.sleep(50)
        assertEquals("nothing is asked for while typing", 6, asked.size)

        gate = CountDownLatch(1)
        eventually("a page is out") { asked.size == 7 }
        vm.setSearch("nowh")
        vm.setSearch("nowhere")
        settles()
        assertEquals("the page that is out is not asked for again", 7, asked.size)
        gate!!.countDown()
        eventually("the search ends") { !vm.state.value.isPaginating }

        assertEquals((1..12).toList(), asked)
    }

    @Test
    fun `a search cleared stops at the page that is out`() {
        val vm = loaded()
        gate = CountDownLatch(1)
        vm.setSearch("nowhere")
        eventually("a page is out") { asked.size == 7 }

        vm.setSearch("")
        gate!!.countDown()
        settles()

        assertEquals((1..7).toList(), asked)
        assertEquals(false, vm.state.value.isPaginating)
    }

    @Test
    fun `a narrowed list scrolled to its end goes on past pages without a match`() {
        titleOf = { if (it == 2 || it == 30) "Rare" else "Page" }
        val vm = loaded()
        vm.setSearch("Rare")
        eventually("the bound is reached") { asked.size == 26 && !vm.state.value.isPaginating }
        assertEquals(1, vm.state.value.displayed.size)

        vm.loadMoreIfNeeded(vm.state.value.displayed.last().id)
        eventually("the next match is found") { vm.state.value.displayed.size == 2 }
        eventually("the feed ends") { !vm.state.value.isPaginating }

        assertEquals((1..40).toList(), asked)
    }

    @Test
    fun `an older page that fails is not nothing matches, and Retry finds it`() {
        pages = 12
        failing = 8
        val vm = loaded()

        vm.setSearch("Page 9")
        eventually("the search stops") { asked.size == 8 && !vm.state.value.isPaginating }
        settles()
        assertEquals(8, asked.size)
        assertEquals(BulletinPlaceholder.FAILED, bulletinPlaceholder(vm.state.value))

        failing = 0
        vm.refresh()
        eventually("it is found") { vm.titles() == listOf("Page 9") }
        assertNull(bulletinPlaceholder(vm.state.value))
    }

    /** The search's last page but one fails, with a match on the page after it. */
    private fun failedLate(): AnnouncementsViewModel {
        failing = 25
        val vm = loaded()
        vm.setSearch("Page 26")
        eventually("the search stops") { asked.lastOrNull() == 25 && !vm.state.value.isPaginating }
        assertEquals(BulletinPlaceholder.FAILED, bulletinPlaceholder(vm.state.value))
        failing = 0
        asked.clear()
        return vm
    }

    @Test
    fun `Retry goes on from the page that failed`() {
        val vm = failedLate()

        vm.retry()
        assertEquals(BulletinPlaceholder.SEARCHING, bulletinPlaceholder(vm.state.value))
        eventually("it is found") { vm.titles() == listOf("Page 26") }
        settles()

        assertEquals(listOf(25, 26), asked)
    }

    @Test
    fun `a pull after a failed page gets past it too`() {
        val vm = failedLate()

        vm.refresh()
        eventually("it is found") { vm.titles() == listOf("Page 26") }
        settles()

        assertEquals((1..26).toList(), asked)
    }

    /** A search of one match or none that stops at its bound, on a feed that goes on past two bounds. */
    private fun rested(title: String = "nowhere"): AnnouncementsViewModel {
        pages = 100
        val vm = loaded()
        vm.setSearch(title)
        eventually("the bound is reached") { asked.size == 26 && !vm.state.value.isPaginating }
        assertTrue("the way on is offered", vm.state.value.canGoOn)
        asked.clear()
        return vm
    }

    @Test
    fun `Retry after the bound was searched asks for the page that failed`() {
        val vm = rested()
        failing = 2
        vm.refresh()
        eventually("the second page fails") { vm.state.value.olderFailed }
        failing = 0
        asked.clear()

        gate = CountDownLatch(1)
        vm.retry()
        assertEquals(BulletinPlaceholder.SEARCHING, bulletinPlaceholder(vm.state.value))
        gate!!.countDown()
        eventually("it is asked for") { asked.isNotEmpty() && !vm.state.value.isPaginating }
        settles()

        assertEquals(listOf(2), asked)
    }

    @Test
    fun `a search that stopped at its bound goes on once asked to`() {
        titleOf = { if (it == 30) "Rare" else "Page" }
        val vm = rested("Rare")
        assertEquals(BulletinPlaceholder.EMPTY, bulletinPlaceholder(vm.state.value))

        vm.loadMore()
        eventually("it is found") { vm.titles() == listOf("Rare") }
        eventually("the next bound is reached") { !vm.state.value.isPaginating }

        assertEquals((27..46).toList(), asked)
    }

    @Test
    fun `a list left behind by an endpoint move asks the new backend for none of its pages`() = runBlocking {
        titleOf = { if (it == 2) "Rare" else "Page" }
        val vm = rested("Rare")
        vm.markAllRead()
        vm.setUnreadOnly(true)
        eventually("none of it is unread") { asked.size == 20 && !vm.state.value.isPaginating }
        asked.clear()

        // As EndpointChange lets go of the backend left, with the list still on the back stack.
        repository.forget()
        cache.clear()
        readState.clear()
        settles()
        assertEquals(emptyList<Int>(), asked)
        assertEquals("the old rows are not written back", emptyList<Any>(), cache.load())

        // The search goes on in the new list, no further than in any other.
        vm.load()
        eventually("the next visit starts over") { asked.size > 20 && !vm.state.value.isPaginating }
        settles()
        assertEquals((1..1 + OlderBulletins.SEARCH_PAGES).toList(), asked)
    }

    @Test
    fun `a list too short to scroll goes on a page at a time`() {
        val vm = loaded()
        assertTrue(vm.state.value.canGoOn)

        vm.loadMore()
        eventually("the next page lands") { asked.size == 7 && !vm.state.value.isPaginating }
        settles()

        assertEquals((1..7).toList(), asked)
        assertTrue(vm.state.value.canGoOn)
    }

    @Test
    fun `a pull on a list let go of meanwhile starts over, and pages on`() {
        val vm = loaded()
        val old = vm.state.value.items.size
        titleOf = { "New" }
        pages = 3
        asked.clear()

        repository.forget()
        vm.refresh()
        eventually("the new list is in") { asked.size == 3 && !vm.state.value.hasMore }
        settles()

        assertEquals(listOf(1, 2, 3), asked)
        assertEquals("none of the $old old ones", 3 * PAGE_SIZE, vm.state.value.items.size)
    }

    @Test
    fun `Retry with no older page to go on from reads the first again`() {
        pages = 1
        failing = 1
        val vm = viewModel()
        vm.load()
        eventually("the load fails") { vm.state.value.loadState is LoadState.Failed }

        failing = 0
        vm.retry()
        eventually("the list loads") { vm.state.value.loadState == LoadState.Loaded }
    }

    @Test
    fun `all marked read, an unread-only list goes on to older bulletins`() {
        pages = 8
        val vm = loaded()
        vm.setUnreadOnly(true)
        settles()
        assertEquals("a screenful is unread", 6, asked.size)

        vm.markAllRead()
        eventually("the older ones show") { vm.state.value.displayed.size == 2 * PAGE_SIZE }

        settles()
        assertEquals((1..8).toList(), asked)
        assertNull(bulletinPlaceholder(vm.state.value))
    }

    @Test
    fun `unread only looks for older unread bulletins`() {
        pages = 8
        val vm = loaded()
        vm.markAllRead()
        assertTrue(vm.state.value.displayed.isNotEmpty())

        vm.setUnreadOnly(true)
        assertEquals(BulletinPlaceholder.SEARCHING, bulletinPlaceholder(vm.state.value))
        eventually("older ones show") { vm.state.value.displayed.size == 2 * PAGE_SIZE }

        assertEquals((1..8).toList(), asked)
    }

    @Test
    fun `a list on the first page with a search typed already walks on from it`() {
        pages = 12
        val vm = viewModel()
        vm.setSearch("Page 11")
        vm.load()
        eventually("the list loads") { vm.state.value.loadState == LoadState.Loaded }
        assertEquals(BulletinPlaceholder.SEARCHING, bulletinPlaceholder(vm.state.value))

        eventually("it is found") { vm.titles() == listOf("Page 11") }
        eventually("the search ends") { !vm.state.value.isPaginating }
        assertEquals((1..12).toList(), asked)
    }

    private companion object {
        const val PAGE_SIZE = 5
    }
}
