package org.ntust.app.tigerduck.network

import android.app.Application
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.shared.RequestStop
import org.ntust.app.tigerduck.util.RequestStopRule
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities

/** What the system's word and a probe's each mean for whether there is a network (tigerduck-app#1249). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class NetworkCheckerTest {
    @get:Rule val stop = RequestStopRule()

    private val context = RuntimeEnvironment.getApplication()
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    private var now = 100_000L
    private var probes = 0
    private var gets: suspend () -> Boolean = { false }

    private fun TestScope.checker() = networkChecker(context, backgroundScope, { now }) { probes++; gets() }

    private fun capabilities(validated: Boolean, captive: Boolean = false): NetworkCapabilities = ShadowNetworkCapabilities.newInstance().also {
        if (captive) shadowOf(it).addCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
        shadowOf(it).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        if (validated) shadowOf(it).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /** The default network's state, as the system says it. */
    private fun system(validated: Boolean) =
        shadowOf(connectivity).setNetworkCapabilities(connectivity.activeNetwork, capabilities(validated))

    /** The other of Wi-Fi and mobile data becomes the default network. */
    private fun switchDefault(validated: Boolean) {
        val before = connectivity.activeNetwork
        val other = if (connectivity.activeNetworkInfo?.type == ConnectivityManager.TYPE_WIFI) ConnectivityManager.TYPE_MOBILE else ConnectivityManager.TYPE_WIFI
        shadowOf(connectivity).setActiveNetworkInfo(connectivity.getNetworkInfo(other))
        assertNotEquals("the default network changed", before, connectivity.activeNetwork)
        system(validated)
    }

    @Test
    fun `a validated network is one, with no probe`() = runTest {
        system(validated = true)
        val checker = checker()

        assertTrue(checker.isAvailable())
        assertTrue(checker.isReachable())
        assertEquals(0, probes)
    }

    @Test
    fun `a network the system could not validate counts once a probe gets through`() = runTest {
        system(validated = false)
        val checker = checker()
        assertFalse(checker.isAvailable())

        gets = { true }
        assertTrue(checker.isReachable())
        assertTrue("the callers that cannot probe know it from then on", checker.isAvailable())
        assertTrue(checker.isReachable())
        assertEquals("kept for 30 s", 1, probes)

        now += 30_000
        gets = { false }
        assertFalse(checker.isReachable())
        assertFalse(checker.isAvailable())
    }

    @Test
    fun `a probe that failed is not kept`() = runTest {
        system(validated = false)
        val checker = checker()

        assertFalse(checker.isReachable())
        gets = { true }

        assertTrue(checker.isReachable())
        assertEquals(2, probes)
    }

    @Test
    fun `callers at once share one probe`() = runTest {
        system(validated = false)
        val held = CompletableDeferred<Boolean>()
        gets = { held.await() }
        val checker = checker()

        val answers = List(3) { async { checker.isReachable() } }
        runCurrent()
        held.complete(true)

        assertEquals(listOf(true, true, true), answers.awaitAll())
        assertEquals(1, probes)
    }

    @Test
    fun `a network validated while the probe was out is taken over the probe's no`() = runTest {
        system(validated = false)
        val held = CompletableDeferred<Boolean>()
        gets = { held.await() }
        val checker = checker()

        val answer = async { checker.isReachable() }
        runCurrent()
        system(validated = true)
        held.complete(false)

        assertTrue(answer.await())
    }

    @Test
    fun `a success is known for five minutes to the callers that do not ask`() = runTest {
        system(validated = false)
        gets = { true }
        val checker = checker()
        checker.isReachable()

        now += 5 * 60_000 - 1
        assertTrue(checker.isAvailable())
        now += 1
        assertFalse(checker.isAvailable())
    }

    /** The first caller's thread is busy as its probe gets through, and a second probe has failed by the time it runs. */
    @Test
    fun `a caller resumed late does not put its older success over a newer failure`() = runTest {
        system(validated = false)
        val first = CompletableDeferred<Boolean>()
        gets = { first.await() }
        val checker = checker()
        val busy = TestCoroutineScheduler()
        val late = CoroutineScope(StandardTestDispatcher(busy)).launch { checker.isReachable() }
        busy.runCurrent()

        first.complete(true)
        runCurrent()
        now += 30_000
        gets = { false }
        assertFalse(checker.isReachable())
        // Late, it finds its answer outdated and asks again, which fails too.
        busy.runCurrent()
        runCurrent()
        busy.advanceUntilIdle()

        assertTrue(late.isCompleted)
        assertFalse(checker.isAvailable())
    }

    @Test
    fun `no answer in 3 s is a no, however often the network changes`() = runTest {
        system(validated = false)
        // Each probe fails after its network has given way to the other one.
        gets = { delay(700); switchDefault(validated = false); false }

        assertFalse(checker().isReachable())

        assertEquals(3_000L, currentTime)
        assertEquals("each network was asked about", 5, probes)
    }

    @Test
    fun `a default network validated while a probe hangs is a yes once the 3 s are over`() = runTest {
        system(validated = false)
        gets = { awaitCancellation() }
        val checker = checker()

        val answer = async { checker.isReachable() }
        advanceTimeBy(1_000)
        switchDefault(validated = true)

        assertTrue(answer.await())
        assertEquals(3_000L, currentTime)
    }

    @Test
    fun `a page left offline refreshes once another's probe gets through the same network`() = runTest {
        system(validated = false)
        val checker = checker()
        var refreshes = 0
        val page = OfflineRetry(checker::isReachable, checker.changes(), backgroundScope) { refreshes++ }
        runCurrent()
        assertFalse(page.online())

        gets = { true }
        assertTrue("the revision poll's", checker.isReachable())
        runCurrent()
        assertEquals(1, refreshes)

        now += 30_000
        checker.isReachable()
        runCurrent()
        assertEquals("nothing is due any more", 1, refreshes)
    }

    @Test
    fun `it tells of a start and of a network that changed, not of its signal`() = runTest {
        val checker = checker()
        var told = 0
        val collecting = launch(UnconfinedTestDispatcher(testScheduler)) { checker.changes().collect { told++ } }
        runCurrent()
        assertEquals("on the return to the app itself", 1, told)

        val callback = shadowOf(connectivity).networkCallbacks.single()
        val network = ShadowNetwork.newInstance(7)
        fun heard(tell: ConnectivityManager.NetworkCallback.() -> Unit): Int {
            val before = told
            callback.tell()
            runCurrent()
            return told - before
        }
        assertEquals(1, heard { onCapabilitiesChanged(network, capabilities(validated = false, captive = true)) })
        assertEquals("signed in at its page, still not validated", 1, heard { onCapabilitiesChanged(network, capabilities(validated = false)) })
        assertEquals(0, heard { onCapabilitiesChanged(network, capabilities(validated = false)) })
        assertEquals(1, heard { onCapabilitiesChanged(network, capabilities(validated = true)) })
        assertEquals(0, heard { onBlockedStatusChanged(network, true) })
        assertEquals(1, heard { onBlockedStatusChanged(network, false) })
        assertEquals("the same network back", 1, heard { onLost(network); onCapabilitiesChanged(network, capabilities(validated = true)) })

        collecting.cancel()
        runCurrent()
        assertEquals("stops watching with its collector", emptySet<Any>(), shadowOf(connectivity).networkCallbacks)
    }

    /** Pages take it as no network, and so ask again by themselves once the app is free ([OfflineRetry]). */
    @Test
    fun `while requests are stopped there is no network, and the end of that is a return`() = runTest(UnconfinedTestDispatcher()) {
        system(validated = true)
        val checker = checker()
        var returns = 0
        backgroundScope.launch { checker.changes().collect { returns++ } }
        RequestStop.set(true)
        assertFalse(checker.isAvailable())
        assertFalse(checker.isReachable())
        assertEquals("nothing asked", 0, probes)

        val before = returns
        RequestStop.set(false)
        assertTrue(checker.isReachable())
        assertEquals(before + 1, returns)
    }
}
