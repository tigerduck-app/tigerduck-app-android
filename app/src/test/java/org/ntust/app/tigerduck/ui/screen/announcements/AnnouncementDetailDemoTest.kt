package org.ntust.app.tigerduck.ui.screen.announcements

import android.app.Application
import android.content.Context
import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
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
import org.ntust.app.tigerduck.debug.DebugFixtureStore
import org.ntust.app.tigerduck.debug.DemoModeInterceptor
import org.ntust.app.tigerduck.demo.DemoDates
import org.ntust.app.tigerduck.demo.DemoFeatures
import org.ntust.app.tigerduck.demo.DemoFixture
import org.ntust.app.tigerduck.mail.MainDispatcherRule
import org.ntust.app.tigerduck.network.BulletinApiClient
import org.ntust.app.tigerduck.ui.screen.announcements.AnnouncementDetailViewModel.State
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * A demo bulletin's page shows the body kept on the device, its summary as on the iPhone, and never
 * the failure of the read demo mode refuses, however long the device takes to read it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AnnouncementDetailDemoTest {

    @get:Rule val main = MainDispatcherRule()

    private val context = RuntimeEnvironment.getApplication()
    private val prefs = AppPreferences(context).apply { announcementApiBaseUrlOverride = "http://127.0.0.1:9/v3" }
    private val fixtures = DebugFixtureStore(context).apply { demoMode = true }
    private val cache = BulletinCache(context)
    private val repository = BulletinRepository()
    private val bulletin = DemoFixture.parse(DemoDates.read(context), DemoFixture.LANG_EN).bulletins!!.first()

    /** The bulletin's reads that demo mode has refused. */
    private val refused = AtomicInteger()
    private val client = OkHttpClient.Builder()
        .addInterceptor { chain ->
            try {
                chain.proceed(chain.request())
            } finally {
                if (chain.request().url.encodedPath.endsWith("/bulletins/${bulletin.id}")) refused.incrementAndGet()
            }
        }
        .addInterceptor(DemoModeInterceptor(fixtures))
        .build()

    private val states = CopyOnWriteArrayList<State>()

    private fun open() {
        val tokens = V3TokenStore(context.getSharedPreferences("v3-tokens-detail-demo", Context.MODE_PRIVATE))
        repository.putSummaries(listOf(bulletin))
        val vm = AnnouncementDetailViewModel(
            SavedStateHandle(mapOf("id" to bulletin.id)),
            BulletinApiClient(client, prefs, AuthTokenManager(tokens, client, prefs, "device-1"), feedsNeedSession = false),
            cache, repository, BulletinReadStateStore(context), testSessions(context),
        )
        val _ = vm.state.onEach { states += it }.launchIn(CoroutineScope(Dispatchers.Unconfined))
    }

    /** The page's IO runs on real threads, so this waits for it rather than for a test clock. */
    private fun eventually(what: String, millis: Long = 5_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + millis
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "never: $what" }
            Thread.sleep(10)
        }
    }

    @Test
    fun `the page shows the kept body, and no failure while the device still reads it`() {
        runBlocking { cache.saveDetail(DemoFeatures.bulletinDetail(bulletin)) }
        // Holds the bulletin's file, as a slow read of it would.
        val holding = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holder = thread {
            runBlocking {
                cache.saveDetail(DemoFeatures.bulletinDetail(bulletin)) { holding.countDown(); release.await(5, TimeUnit.SECONDS) }
            }
        }
        holding.await(5, TimeUnit.SECONDS)
        open()
        eventually("the read is refused") { refused.get() > 0 }
        // Time for the refusal to reach the page; too little only lets a failure go unseen.
        runCatching { eventually("a failure", millis = 300) { states.any { it is State.Failed } } }

        release.countDown()
        eventually("the body shows") { states.last() is State.Loaded }
        holder.join()

        assertTrue("$states", states.none { it is State.Failed })
        assertEquals(bulletin.summary, BulletinBodyRenderer.bodyMarkdown((states.last() as State.Loaded).detail))
    }

    @Test
    fun `a bulletin with nothing kept still says it did not load`() {
        open()
        eventually("the failure shows") { states.last() is State.Failed }

        assertEquals(bulletin, (states.last() as State.Failed).summary)
    }
}
