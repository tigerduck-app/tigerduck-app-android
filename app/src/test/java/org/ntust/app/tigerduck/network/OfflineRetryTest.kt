package org.ntust.app.tigerduck.network

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A page's refresh that found no network is made again once there is one, and only then (tigerduck-app#1249). */
@OptIn(ExperimentalCoroutinesApi::class)
class OfflineRetryTest {
    private var network = false
    private var refreshes = 0
    private val returns = MutableSharedFlow<Unit>()

    private fun TestScope.retry() = OfflineRetry(
        { network }, returns, CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
    ) { refreshes++ }

    @Test
    fun `a refresh that found no network is made once, when the network is back`() = runTest {
        val retry = retry()
        assertFalse(retry.online())

        returns.emit(Unit)
        assertEquals("still offline: stays due, and quiet", 0, refreshes)

        network = true
        returns.emit(Unit)
        returns.emit(Unit)
        assertEquals(1, refreshes)
    }

    @Test
    fun `a refresh that had a network is not made again`() = runTest {
        val retry = retry()
        returns.emit(Unit)
        network = true
        assertTrue(retry.online())
        retry.watch {}

        returns.emit(Unit)

        assertEquals(0, refreshes)
    }

    @Test
    fun `a refresh since, by a pull, leaves nothing due`() = runTest {
        val retry = retry()
        retry.online()
        network = true
        retry.online()

        returns.emit(Unit)

        assertEquals(0, refreshes)
    }

    @Test
    fun `a fetch begun offline is made again after it ends, not beside it`() = runTest {
        val retry = retry()
        val fetching = CompletableDeferred<Unit>()
        val fetch = launch { retry.watch { fetching.await() } }
        runCurrent()

        network = true
        returns.emit(Unit)
        assertEquals("the fetch is still out", 0, refreshes)

        fetching.complete(Unit)
        fetch.join()
        assertEquals(1, refreshes)
    }

    @Test
    fun `a fetch that ends offline too waits for the network`() = runTest {
        val retry = retry()
        retry.watch {}
        assertEquals(0, refreshes)

        network = true
        returns.emit(Unit)
        assertEquals(1, refreshes)
    }
}
