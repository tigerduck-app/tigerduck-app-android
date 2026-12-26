@file:OptIn(ExperimentalCoroutinesApi::class)

package org.ntust.app.tigerduck.ui.screen.coursemoodle

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A Moodle page's pull: its refresh shows from the release until it ends, and a pull meanwhile
 * starts no second one (iOS `PullRefresh`, tigerduck-app 8dee7619).
 */
class MoodlePullTest {
    private val scope = TestScope(StandardTestDispatcher())

    @Test
    fun `the pull shows its refresh from the release until the refresh ends`() = scope.runTest {
        val pull = MoodlePull(backgroundScope)
        val held = CompletableDeferred<Unit>()

        pull.refresh { held.await() }
        assertTrue("refreshing as soon as it is let go", pull.isRefreshing)
        testScheduler.runCurrent()
        assertTrue("refreshing while the refresh runs", pull.isRefreshing)

        held.complete(Unit)
        testScheduler.runCurrent()
        assertFalse(pull.isRefreshing)
    }

    @Test
    fun `a pull while its refresh runs starts no second one`() = scope.runTest {
        val pull = MoodlePull(backgroundScope)
        val held = CompletableDeferred<Unit>()
        var runs = 0

        pull.refresh { runs++; held.await() }
        testScheduler.runCurrent()
        pull.refresh { runs++ }
        testScheduler.runCurrent()
        assertEquals(1, runs)

        held.complete(Unit)
        testScheduler.runCurrent()
        pull.refresh { runs++ }
        testScheduler.runCurrent()
        assertEquals("the next pull, once it ended, refreshes again", 2, runs)
    }
}
