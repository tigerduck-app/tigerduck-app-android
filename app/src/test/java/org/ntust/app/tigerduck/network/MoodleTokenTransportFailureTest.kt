package org.ntust.app.tigerduck.network

import android.app.Application
import android.content.Context
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.auth.PersistedStoredPasswordLatch
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLHandshakeException

/**
 * A request of Moodle's sign-in that never got an answer comes out as
 * [MoodleWebserviceError.TransientNetwork], which keeps what failed underneath, so a certificate
 * or pin failure is not taken for a dropped connection and asked again (#882).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class MoodleTokenTransportFailureTest {

    private class Tokens : MoodleTokenPairStore {
        override var token: String? = "made-up-wstoken"
        override var privateToken: String? = null
        override var studentId: String? = "B00015999"
        override var password: String? = "made-up-password"

        override fun storeIfSignedIn(studentId: String, token: String, privateToken: String?): Boolean = false
    }

    private fun TestScope.service(failure: () -> IOException): MoodleTokenService {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("moodle-transport-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val tokens = Tokens()
        val latch = PersistedStoredPasswordLatch(prefs, now = { 0L }) { tokens.studentId!! to tokens.password!! }
        val client = OkHttpClient.Builder().addInterceptor { throw failure() }.build()
        return MoodleTokenService(
            clientFor = { client },
            tokenStore = tokens,
            passwordLatch = latch,
            scope = backgroundScope,
            newCookieJar = { SignInCookieJar() },
            now = { 0L },
        )
    }

    private suspend fun failureOf(service: MoodleTokenService): Throwable {
        try {
            service.signInToWebsite()
        } catch (e: MoodleWebserviceError.TransientNetwork) {
            return e
        }
        fail("expected the request's failure")
        throw AssertionError()
    }

    @Test
    fun `a certificate the handshake refused is not retried`() = runTest(UnconfinedTestDispatcher()) {
        val error = failureOf(service { SSLHandshakeException("pins not met") })

        assertTrue(error.cause is SSLHandshakeException)
        assertFalse(isTransientFailure(error))
    }

    @Test
    fun `a timeout is`() = runTest(UnconfinedTestDispatcher()) {
        val error = failureOf(service { SocketTimeoutException("timeout") })

        assertTrue(isTransientFailure(error))
    }
}
