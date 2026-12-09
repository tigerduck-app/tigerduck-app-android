package org.ntust.app.tigerduck.network

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.auth.InMemoryStoredPasswordLatch
import org.ntust.app.tigerduck.auth.PasswordSentFailure
import org.ntust.app.tigerduck.ui.component.ServerKind
import org.ntust.app.tigerduck.ui.component.retryingTransient
import java.net.SocketTimeoutException

/**
 * A Moodle token renewal that posted the stored password and then lost its answer is the last
 * attempt for every caller waiting on it, the ones that joined it included (#882): the school
 * may have counted the post as a refusal, and a resend would count as another. Made-up account.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PasswordSentRetryTest {

    private class Tokens : MoodleTokenCoordinator.Tokens {
        override var token: String? = "dead"
        override var studentId: String? = "B11300001"
        override var password: String? = "made-up-password"
        override fun storeIfSignedIn(studentId: String, token: String): Boolean {
            if (this.studentId != studentId) return false
            this.token = token
            return true
        }
    }

    private val tokens = Tokens()
    private val latch = InMemoryStoredPasswordLatch()

    /** Each post of the password, as the school would see it. */
    private var posts = 0
    private val posting = CompletableDeferred<Unit>()
    private val answer = CompletableDeferred<Unit>()

    private fun TestScope.coordinator() = MoodleTokenCoordinator(
        tokens = tokens,
        login = { _, _, passwordPosting ->
            passwordPosting.post {
                posts++
                posting.complete(Unit)
                answer.await()
                throw SocketTimeoutException("the answer never came")
            }
        },
        scope = backgroundScope,
        now = { 1_000_000L },
        pauseMs = 300_000L,
        passwordLatch = latch,
    )

    @Test
    fun `a caller that joined a renewal whose post lost its answer does not send the password again`() =
        runTest(UnconfinedTestDispatcher()) {
            val coordinator = coordinator()
            val first = async { runCatching { retryingTransient(ServerKind.MOODLE) { coordinator.renew("dead") } } }
            posting.await()
            // Joins the renewal under way, its post already out.
            val joined = async { runCatching { retryingTransient(ServerKind.MOODLE) { coordinator.renew("dead") } } }
            runCurrent()

            answer.complete(Unit)
            val firstFailure = first.await().exceptionOrNull()
            val joinedFailure = joined.await().exceptionOrNull()

            assertEquals("the school saw the password once", 1, posts)
            assertEquals(0L, currentTime)
            for (failure in listOf(firstFailure, joinedFailure)) {
                assertTrue("$failure", failure is PasswordSentFailure)
                assertFalse(isTransientFailure(failure!!))
            }
            assertTrue("a timeout still reads as the network to the screens", MoodleWebserviceError.isNetwork(joinedFailure))
        }
}
