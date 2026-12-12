package org.ntust.app.tigerduck.ui.screen.announcements

import android.app.Application
import android.content.Context
import androidx.lifecycle.SavedStateHandle
import com.google.gson.Gson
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
import org.junit.Assert.assertFalse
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
import org.ntust.app.tigerduck.ui.screen.announcements.AnnouncementDetailViewModel.State
import org.ntust.app.tigerduck.network.model.BulletinDetail
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * A bulletin's own page and the feed's session, as the list's: the Play build signed out asks
 * nothing and says to sign in, a bulletin notification opened signed out included, and loads once
 * signed in; F-Droid refused for want of a session says the feed is not available on F-Droid.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class AnnouncementDetailSessionTest {

    @get:Rule val main = MainDispatcherRule()

    private val context = RuntimeEnvironment.getApplication()
    private val prefs = AppPreferences(context).apply { announcementApiBaseUrlOverride = "http://127.0.0.1:9/v3" }
    private val sessions = testSessions(context)
    private val signedIn = MutableStateFlow(false).also(sessions.school::signedInFrom)
    private val tokens = V3TokenStore(context.getSharedPreferences("v3-tokens-detail-session", Context.MODE_PRIVATE))
    private val readState = BulletinReadStateStore(context)

    /** The status the bulletin's read answers with; the taxonomy is never answered. */
    @Volatile private var detailStatus = 200

    /** Each request's path, and the Authorization of each read of the bulletin. */
    private val requests = CopyOnWriteArrayList<String>()
    private val detailReads = CopyOnWriteArrayList<String?>()
    private val detailAnswers = AtomicInteger()

    /** Holds each answer to the bulletin's read until opened, when set. */
    @Volatile private var detailGate: CountDownLatch? = null

    /** The IO thread the detail read last ran on. */
    @Volatile private var detailThread: Thread? = null

    private val client = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val request = chain.request()
            requests += request.url.encodedPath
            val detail = request.url.encodedPath.endsWith("/bulletins/1")
            if (detail) detailReads += request.header("Authorization")
            if (detail) { detailThread = Thread.currentThread(); detailGate?.await(5, TimeUnit.SECONDS) }
            if (detail) detailAnswers.incrementAndGet()
            val code = if (detail) detailStatus else 503
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("")
                .body((if (code == 200) DETAIL else """{"error":"missing_bearer_token"}""").toResponseBody("application/json".toMediaType()))
                .build()
        }
        .build()

    private val cache = BulletinCache(context)
    private val repository = BulletinRepository()

    private fun viewModel(feedsNeedSession: Boolean): AnnouncementDetailViewModel {
        val api = BulletinApiClient(client, prefs, AuthTokenManager(tokens, client, prefs, "device-1"), feedsNeedSession)
        return AnnouncementDetailViewModel(
            SavedStateHandle(mapOf("id" to 1)), api, cache, repository, readState, sessions,
        )
    }

    /** Whether [thread] is parked and past every call and this app's code: idle, done with what it ran. */
    private fun idle(thread: Thread?) = thread != null &&
        thread.state in setOf(Thread.State.WAITING, Thread.State.TIMED_WAITING) &&
        thread.stackTrace.none { it.className.startsWith("okhttp3") || it.className.startsWith("org.ntust") }

    /** The page's IO runs on real threads, so this waits for it rather than for a test clock. */
    private fun eventually(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "never: $what" }
            Thread.sleep(10)
        }
    }

    @Test
    fun `signed out, the Play build asks nothing and the page says to sign in`() {
        val vm = viewModel(feedsNeedSession = true)
        vm.reload()

        assertEquals(State.SignedOut, vm.state.value)
        assertEquals(emptyList<String>(), requests)
        assertFalse("not read, as it never showed", 1 in readState.readIds.value)
    }

    @Test
    fun `a sign-in loads the bulletin, with the session`() {
        val vm = viewModel(feedsNeedSession = true)

        tokens.save("access-1", "refresh-1", Long.MAX_VALUE)
        signedIn.value = true
        sessions.schoolChanged(signedIn = true, reason = SignOutReason.SCHOOL)
        eventually("the bulletin loads") { vm.state.value is State.Loaded }

        assertEquals("One", (vm.state.value as State.Loaded).detail.title)
        assertEquals(listOf<String?>("Bearer access-1"), detailReads)
        assertTrue("read once shown", 1 in readState.readIds.value)
    }

    @Test
    fun `a sign-out while the bulletin is up says to sign in`() {
        tokens.save("access-1", "refresh-1", Long.MAX_VALUE)
        signedIn.value = true
        val vm = viewModel(feedsNeedSession = true)
        eventually("the bulletin loads") { vm.state.value is State.Loaded }

        signedIn.value = false
        sessions.schoolChanged(signedIn = false, reason = SignOutReason.SCHOOL)

        assertEquals(State.SignedOut, vm.state.value)
    }

    @Test
    fun `a read the sign-out let go of fails without covering the prompt to sign in`() {
        // Main as Android's: the failure waits there for its turn, after the sign-out's cancel, and
        // is thrown all the same. An unconfined Main runs it at once, and drops it for the cancel.
        val main = StandardTestDispatcher().also(Dispatchers::setMain)
        detailGate = CountDownLatch(1)
        tokens.save("access-1", "refresh-1", Long.MAX_VALUE)
        signedIn.value = true
        val vm = viewModel(feedsNeedSession = true)
        eventually("the bulletin is asked for") { main.scheduler.runCurrent(); detailReads.size == 1 }

        signedIn.value = false
        sessions.schoolChanged(signedIn = false, reason = SignOutReason.SCHOOL)
        main.scheduler.runCurrent()
        assertEquals(State.SignedOut, vm.state.value)
        detailStatus = 503
        detailGate!!.countDown()
        eventually("the read is answered") { detailAnswers.get() == 1 }
        // Its IO thread hands the failure to Main as it ends the read, then parks, idle.
        eventually("the read's IO thread is idle") { idle(detailThread) }
        main.scheduler.runCurrent()

        assertEquals(State.SignedOut, vm.state.value)
    }

    @Test
    fun `the copy on the disk read past a sign-out leaves the page saying to sign in`() {
        val stored = Gson().fromJson(DETAIL, BulletinDetail::class.java)
        runBlocking { cache.saveDetail(stored) }
        // The bulletin's lock held, so the page's read of the copy waits for the sign-out.
        val held = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holder = thread {
            runBlocking { cache.saveDetail(stored) { held.countDown(); release.await(5, TimeUnit.SECONDS); false } }
        }
        held.await(5, TimeUnit.SECONDS)
        detailStatus = 503
        tokens.save("access-1", "refresh-1", Long.MAX_VALUE)
        signedIn.value = true
        val vm = viewModel(feedsNeedSession = true)
        eventually("the read fails") { vm.state.value is State.Failed }

        signedIn.value = false
        sessions.schoolChanged(signedIn = false, reason = SignOutReason.SCHOOL)
        release.countDown()
        holder.join()
        Thread.sleep(100)

        assertEquals(State.SignedOut, vm.state.value)
        assertEquals("the sign-out ended the visit's read of it", null, repository.detail(1))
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
    fun `a sign-out and a sign-in heard late read the bulletin again for the next sign-in`() {
        tokens.save("access-1", "refresh-1", Long.MAX_VALUE)
        signedIn.value = true
        val vm = viewModel(feedsNeedSession = true)
        eventually("the bulletin loads") { vm.state.value is State.Loaded }

        // Signed in again before the page heard of the sign-out: it reads signed in at both events.
        signOutUnheard()
        tokens.save("access-2", "refresh-2", Long.MAX_VALUE)
        signedIn.value = true
        sessions.schoolChanged(signedIn = false, reason = SignOutReason.SCHOOL)
        sessions.schoolChanged(signedIn = true, reason = SignOutReason.SCHOOL)
        eventually("the bulletin is read again") { detailReads.size == 2 }

        assertEquals(listOf<String?>("Bearer access-1", "Bearer access-2"), detailReads)
        eventually("the bulletin loads again") { vm.state.value is State.Loaded }
    }

    @Test
    fun `a bulletin read under a sign-in that has ended is not kept`() {
        detailGate = CountDownLatch(1)
        tokens.save("access-1", "refresh-1", Long.MAX_VALUE)
        signedIn.value = true
        val vm = viewModel(feedsNeedSession = true)
        eventually("the bulletin is asked for") { detailReads.size == 1 }

        // Signed out and in again, the page not told yet, and the answer lands past the wipe.
        signOutUnheard()
        signedIn.value = true
        detailGate!!.countDown()
        eventually("the read is answered") { detailAnswers.get() == 1 }
        eventually("the read's IO thread is idle") { idle(detailThread) }
        Thread.sleep(100)

        assertEquals(null, repository.detail(1))
        assertEquals(null, runBlocking { cache.loadDetail(1) })
        assertFalse(vm.state.value is State.Loaded)
    }

    @Test
    fun `the old visit's copy from the disk does not come back after a quick switch`() =
        quickSwitchAroundTheOldDiskRead(heardFirst = true)

    @Test
    fun `the old visit's copy from the disk read past the sign-out is not kept before the page hears of it`() =
        quickSwitchAroundTheOldDiskRead(heardFirst = false)

    /**
     * The old visit's read of the copy on the disk, held on the bulletin's lock, lands past a quick
     * switch and the wipe that takes the copy: on Main behind the switch's events when [heardFirst],
     * else ahead of them. Either way it is not kept, and the page, read again under the next
     * sign-in and failing, shows the failure rather than the copy the wipe took.
     */
    private fun quickSwitchAroundTheOldDiskRead(heardFirst: Boolean) {
        val main = StandardTestDispatcher().also(Dispatchers::setMain)
        val stored = Gson().fromJson(DETAIL, BulletinDetail::class.java)
        runBlocking { cache.saveDetail(stored) }
        val held = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holder = thread {
            runBlocking { cache.saveDetail(stored) { held.countDown(); release.await(5, TimeUnit.SECONDS); false } }
        }
        held.await(5, TimeUnit.SECONDS)
        detailStatus = 503
        tokens.save("access-1", "refresh-1", Long.MAX_VALUE)
        signedIn.value = true
        val vm = viewModel(feedsNeedSession = true)
        eventually("the read fails") { main.scheduler.runCurrent(); vm.state.value is State.Failed }

        // A quick switch, the wipe of the disk still to come.
        sessions.school.signIns.end()
        sessions.school.open()
        val tell = {
            sessions.schoolChanged(signedIn = false, reason = SignOutReason.SCHOOL)
            sessions.schoolChanged(signedIn = true, reason = SignOutReason.SCHOOL)
        }
        if (heardFirst) tell()
        // The old visit reads the copy, then the wipe takes it: its lock is fair.
        release.countDown()
        holder.join()
        runBlocking { cache.clear() }
        if (!heardFirst) { Thread.sleep(50); tell() }
        eventually("the bulletin is read again") { main.scheduler.runCurrent(); detailAnswers.get() == 2 }
        eventually("the read's IO thread is idle") { idle(detailThread) }
        repeat(5) { main.scheduler.runCurrent(); Thread.sleep(20) }

        assertEquals(State.Failed::class, vm.state.value::class)
        assertEquals(null, repository.detail(1))
    }

    @Test
    fun `F-Droid's page reads the bulletin again once the sign-out's session opens`() {
        signedIn.value = true
        val vm = viewModel(feedsNeedSession = false)
        eventually("the bulletin loads") { vm.state.value is State.Loaded }

        // The event comes while the sign-out still holds the session closed, before its wipe is done.
        signedIn.value = false
        sessions.school.signIns.end()
        sessions.schoolChanged(signedIn = false, reason = SignOutReason.SCHOOL)
        Thread.sleep(100)
        assertEquals("nothing goes under the sign-in that ended", 1, detailReads.size)
        sessions.school.open()
        eventually("the bulletin is read again") { detailReads.size == 2 }

        eventually("the bulletin loads again") { vm.state.value is State.Loaded }
        assertEquals(listOf<String?>(null, null), detailReads)
    }

    @Test
    fun `F-Droid refused for want of a session says the feed is not available`() {
        detailStatus = 401
        val vm = viewModel(feedsNeedSession = false)

        eventually("the page settles") { vm.state.value !is State.Loading }

        assertEquals(State.Unavailable, vm.state.value)
        assertEquals(listOf<String?>(null), detailReads)
    }

    @Test
    fun `F-Droid's page loads again once the backend answers it again`() {
        detailStatus = 401
        val vm = viewModel(feedsNeedSession = false)
        eventually("the page settles") { vm.state.value !is State.Loading }

        detailStatus = 200
        vm.reload()
        eventually("the bulletin loads") { vm.state.value is State.Loaded }
    }

    private companion object {
        const val DETAIL = """{"id":1,"external_id":"e1","title":"One","content_tags":[],"body_clean":"Body","posted_at":"2026-10-01T00:00:00Z"}"""
    }
}
