package org.ntust.app.tigerduck.ui.screen.coursemoodle

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.auth.PasswordSentFailure
import org.ntust.app.tigerduck.network.MoodleWebserviceError
import org.ntust.app.tigerduck.network.UnreadableAnswerException
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.net.SocketTimeoutException
import javax.net.ssl.SSLHandshakeException

/**
 * A sign-in page with no form says what the school said, as a refusal does; only the school's word
 * that the password is wrong asks to check it (#928).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en")
class MoodleSsoErrorTextTest {

    private val resources = RuntimeEnvironment.getApplication().resources

    @Test
    fun `a sign-in page with no form reads as the school's refusal`() {
        assertEquals(
            moodleErrorText(resources, MoodleWebserviceError.SsoLoginRejected("Too many attempts")),
            moodleErrorText(resources, MoodleWebserviceError.SsoLoginFormUnavailable("Too many attempts")),
        )
    }

    @Test
    fun `only a wrong password asks to check the account and password`() {
        assertEquals(
            "NTUST SSO rejected the Moodle authorization. Please verify your credentials.",
            moodleErrorText(resources, MoodleWebserviceError.SsoLoginRejected(null)),
        )
        listOf(
            MoodleWebserviceError.SsoLoginFormUnavailable(null),
            MoodleWebserviceError.SignInNotAccepted("請先完成驗證碼"),
            MoodleWebserviceError.SignInNotAccepted(null),
            MoodleWebserviceError.SignInWaiting(),
        ).forEach { error ->
            assertEquals("$error", "Auto sign-in failed", moodleErrorText(resources, error))
        }
    }

    @Test
    fun `a certificate or a pin not met, a page in place of an answer and a lost answer read as the network`() {
        listOf(
            SSLHandshakeException("pins not met"),
            MoodleWebserviceError.TransientNetwork("handshake").apply { initCause(SSLHandshakeException("pins")) },
            UnreadableAnswerException("Moodle answered a page"),
            PasswordSentFailure(MoodleWebserviceError.TransientNetwork("timeout").apply { initCause(SocketTimeoutException("read")) }),
        ).forEach { error ->
            assertEquals("$error", "Unable to connect. Please check your network connection.", moodleErrorText(resources, error))
        }
    }
}
