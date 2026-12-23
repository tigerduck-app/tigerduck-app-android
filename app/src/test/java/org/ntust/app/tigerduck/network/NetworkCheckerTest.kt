package org.ntust.app.tigerduck.network

import android.app.Application
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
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
    private val context = RuntimeEnvironment.getApplication()
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    private var now = 100_000L
    private var probes = 0
    private var gets: suspend () -> Boolean = { false }

    private fun TestScope.checker() = networkChecker(context, backgroundScope, { now }) { probes++; gets() }

    private fun capabilities(validated: Boolean): NetworkCapabilities = ShadowNetworkCapabilities.newInstance().also {
        shadowOf(it).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        if (validated) shadowOf(it).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /** The default network's state, as the system says it. */
    private fun system(validated: Boolean) =
        shadowOf(connectivity).setNetworkCapabilities(connectivity.activeNetwork, capabilities(validated))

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
        assertEquals(1, heard { onCapabilitiesChanged(network, capabilities(validated = false)) })
        assertEquals(0, heard { onCapabilitiesChanged(network, capabilities(validated = false)) })
        assertEquals(1, heard { onCapabilitiesChanged(network, capabilities(validated = true)) })
        assertEquals(0, heard { onBlockedStatusChanged(network, true) })
        assertEquals(1, heard { onBlockedStatusChanged(network, false) })
        assertEquals("the same network back", 1, heard { onLost(network); onCapabilitiesChanged(network, capabilities(validated = true)) })

        collecting.cancel()
        runCurrent()
        assertEquals("stops watching with its collector", emptySet<Any>(), shadowOf(connectivity).networkCallbacks)
    }
}
