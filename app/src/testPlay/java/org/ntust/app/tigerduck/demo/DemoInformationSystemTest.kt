package org.ntust.app.tigerduck.demo

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.auth.AccountWorld
import org.ntust.app.tigerduck.auth.PersistedStoredPasswordLatch
import org.ntust.app.tigerduck.auth.accountWorld
import org.ntust.app.tigerduck.auth.session.SignOutReason
import org.ntust.app.tigerduck.debug.DemoModeInterceptor
import org.ntust.app.tigerduck.mail.MainDispatcherRule
import org.ntust.app.tigerduck.network.networkChecker
import org.ntust.app.tigerduck.network.NtustPortalService
import org.ntust.app.tigerduck.network.NtustSessionManager
import org.ntust.app.tigerduck.network.SsoLoginService
import org.ntust.app.tigerduck.ui.component.ServerStatusTracker
import org.ntust.app.tigerduck.ui.screen.informationsystem.InformationSystemViewModel
import org.ntust.app.tigerduck.ui.screen.informationsystem.InformationSystemViewModel.LoadState
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities

/**
 * The Information System in the demo account (What's New 4.1.0's first page): the portal's
 * services from `assets/demo.json`, kept where the portal's scrape keeps them, which the page
 * shows while the demo refuses the scrape, with the network on or off. Play only, as
 * [accountWorld] is.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class DemoInformationSystemTest {

    @get:Rule val main = MainDispatcherRule()

    private val context = RuntimeEnvironment.getApplication()
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val idleScope = CoroutineScope(Job().apply { cancel() })

    private val fixture by lazy { DemoFixture.parse(DemoDates.read(context), DemoFixture.LANG_ZH) }

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
    }

    /** Demo mode is the process's: a test that ends signed in to the demo must not leave it on for the next. */
    @After
    fun tearDown() {
        appScope.cancel()
        ServerStatusTracker.exitDemoMode()
    }

    private fun world(): AccountWorld = accountWorld(
        context, context.getSharedPreferences("demo-portal-credentials", Context.MODE_PRIVATE), appScope, idleScope,
    )

    private suspend fun AccountWorld.demoSignIn(): Boolean = auth.login(fixture.studentId!!, fixture.schoolPassword!!)

    /** The page over the world's stores, its scrape on the school's client as the app builds it. */
    private fun AccountWorld.page(): InformationSystemViewModel {
        val school = NtustSessionManager(appPrefs, DemoModeInterceptor(fixtures), session = sessions.school)
        val portal = NtustPortalService(school, SsoLoginService(school, PersistedStoredPasswordLatch(context, credentials)), portalLinksCache)
        return InformationSystemViewModel(context, auth, portal, networkChecker(context), sessions)
    }

    private fun network(on: Boolean) {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val capabilities = ShadowNetworkCapabilities.newInstance()
        if (on) {
            shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }
        shadowOf(manager).setNetworkCapabilities(manager.activeNetwork, capabilities)
        assertEquals(on, networkChecker(context).isAvailable())
    }

    /**
     * The page once it shows both pages' lists and loads no more: the cache and the scrape run on
     * threads of their own, and the cache puts the other language's list in a later update than
     * the page's own, so a page with only its own list is not shown yet.
     */
    private suspend fun InformationSystemViewModel.shown(): InformationSystemViewModel.State = withTimeout(10_000L) {
        while (state.value.items.isEmpty() || state.value.otherItems.isEmpty() || state.value.loadState == LoadState.Loading) delay(20)
        state.value
    }

    private fun assertListsTheDemoServices(state: InformationSystemViewModel.State) {
        val pages = fixture.informationSystem!!
        assertEquals(pages.getValue(DemoFixture.LANG_ZH), state.items)
        assertEquals(pages.getValue(DemoFixture.LANG_EN), state.otherItems)
        assertEquals(state.items, state.displayed)
    }

    @Test
    fun `the page lists the demo's services with the network on, which the demo refuses`() = runBlocking {
        network(on = true)
        val world = world()
        assertTrue(world.demoSignIn())
        val page = world.page()

        page.load(useEnglish = false)

        assertListsTheDemoServices(page.shown())
        // The English page's names find the Chinese page's services too.
        page.setSearch("Scholarships")
        assertEquals(listOf("獎助學金 (Scholarships)"), page.state.value.displayed.map { it.name })
    }

    @Test
    fun `the page lists the demo's services with the network off`() = runBlocking {
        network(on = false)
        val world = world()
        assertTrue(world.demoSignIn())
        val page = world.page()

        page.load(useEnglish = false)

        assertListsTheDemoServices(page.shown())
    }

    @Test
    fun `the demo's services leave with its sign-out`() = runBlocking {
        val world = world()
        assertTrue(world.demoSignIn())
        val studentId = fixture.studentId!!.trim().uppercase()
        assertTrue(world.portalLinksCache.load(DemoFixture.LANG_ZH, studentId)?.links.orEmpty().isNotEmpty())

        world.plans.signOut(SignOutReason.SCHOOL)
        withTimeout(10_000L) { world.sessions.school.awaitOpen() }

        assertNull(world.portalLinksCache.load(DemoFixture.LANG_ZH, studentId))
        assertNull(world.portalLinksCache.load(DemoFixture.LANG_EN, studentId))
    }
}
