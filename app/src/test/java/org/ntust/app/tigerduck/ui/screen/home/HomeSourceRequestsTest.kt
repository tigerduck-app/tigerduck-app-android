package org.ntust.app.tigerduck.ui.screen.home

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.ntust.app.tigerduck.ui.component.ServerKind
import org.ntust.app.tigerduck.ui.component.ServerStatus
import org.ntust.app.tigerduck.ui.component.ServerStatusTracker
import java.net.UnknownHostException

/**
 * Home's sign-in ahead of course selection (#882): one that does not get through is course
 * selection's failure, red at once and never asked again, since it may have posted the stored
 * password. It used to leave the source as it was, with no dot for a source that failed.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeSourceRequestsTest {

    @After
    fun tearDown() = ServerStatusTracker.reset()

    @Test
    fun `a sign-in that did not get through fails course selection at once`() = runTest {
        var asked = 0

        assertFalse(signedInForCourseSelection { asked++; false })

        assertEquals(1, asked)
        assertEquals(0L, currentTime)
        assertEquals(ServerStatus.FAILED, ServerStatusTracker.status(ServerKind.COURSE_SELECTION))
    }

    @Test
    fun `one that threw does too`() = runTest {
        assertFalse(signedInForCourseSelection { throw UnknownHostException("ssoam2.ntust.edu.tw") })

        assertEquals(ServerStatus.FAILED, ServerStatusTracker.status(ServerKind.COURSE_SELECTION))
    }

    @Test
    fun `one that got through leaves the status to course selection's answer`() = runTest {
        assertTrue(signedInForCourseSelection { true })

        assertEquals(ServerStatus.UNKNOWN, ServerStatusTracker.status(ServerKind.COURSE_SELECTION))
    }

    @Test
    fun `a cancellation is passed on and says nothing`() = runTest {
        try {
            signedInForCourseSelection { throw CancellationException("signed out") }
            fail("the cancellation should reach the caller")
        } catch (_: CancellationException) {
        }

        assertEquals(ServerStatus.UNKNOWN, ServerStatusTracker.status(ServerKind.COURSE_SELECTION))
    }
}
