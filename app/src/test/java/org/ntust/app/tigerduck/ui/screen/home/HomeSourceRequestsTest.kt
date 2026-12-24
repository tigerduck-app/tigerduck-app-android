package org.ntust.app.tigerduck.ui.screen.home

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.ntust.app.tigerduck.auth.PasswordAttempt
import org.ntust.app.tigerduck.network.SsoLoginError
import org.ntust.app.tigerduck.ui.component.ServerKind
import org.ntust.app.tigerduck.ui.component.ServerStatus
import org.ntust.app.tigerduck.ui.component.ServerStatusTracker
import java.net.UnknownHostException

/**
 * Home's sign-in ahead of course selection (#882): one that does not get through is course
 * selection's failure, never asked again once it may have posted the stored password; one that
 * failed for a moment before that is (#884). It used to leave the source as it was, with no dot for a source that failed.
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
            signedInForCourseSelection { _ -> throw CancellationException("signed out") }
            fail("the cancellation should reach the caller")
        } catch (_: CancellationException) {
        }

        assertEquals(ServerStatus.UNKNOWN, ServerStatusTracker.status(ServerKind.COURSE_SELECTION))
    }

    /** A cold start signs in to course selection first, so its outage is met there (#884). */
    @Test
    fun `one that met a 5xx before the password went out is asked again before the source turns red`() = runTest {
        var asked = 0

        val signedIn = signedInForCourseSelection { failed ->
            assertEquals(ServerStatus.UNKNOWN, ServerStatusTracker.status(ServerKind.COURSE_SELECTION))
            if (++asked < 3) failed(SsoLoginError.HttpStatus(503))
            asked == 3
        }

        assertTrue(signedIn)
        assertEquals(3, asked)
        assertEquals(4_000L, currentTime)
        assertEquals(ServerStatus.UNKNOWN, ServerStatusTracker.status(ServerKind.COURSE_SELECTION))
    }

    @Test
    fun `one that posted the password is never asked again, whatever failed after`() = runTest {
        var posts = 0

        val signedIn = signedInForCourseSelection { failed ->
            try {
                posts++
                currentCoroutineContext()[PasswordAttempt]?.sentPassword = true // as a post marks it
                throw SsoLoginError.HttpStatus(503)
            } catch (e: Exception) {
                failed(e)
                false
            }
        }

        assertFalse(signedIn)
        assertEquals(1, posts)
        assertEquals(0L, currentTime)
        assertEquals(ServerStatus.FAILED, ServerStatusTracker.status(ServerKind.COURSE_SELECTION))
    }

    @Test
    fun `one the school refused is never asked again`() = runTest {
        var asked = 0

        assertFalse(signedInForCourseSelection { failed -> asked++; failed(SsoLoginError.LoginFailed("wrong")); false })

        assertEquals(1, asked)
        assertEquals(0L, currentTime)
    }
}
