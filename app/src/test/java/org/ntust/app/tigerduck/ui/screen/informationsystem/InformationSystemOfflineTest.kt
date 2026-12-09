package org.ntust.app.tigerduck.ui.screen.informationsystem

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.auth.PasswordSentFailure
import java.net.SocketTimeoutException

/** No network keeps what the page shows, also when the sign-in that failed had sent the password. */
class InformationSystemOfflineTest {

    @Test
    fun `a dropped answer after the password went out is still no network`() {
        assertTrue(SocketTimeoutException("timeout").isOffline)
        assertTrue(PasswordSentFailure(SocketTimeoutException("timeout")).isOffline)
    }

    @Test
    fun `anything else after the password went out is not`() {
        assertFalse(PasswordSentFailure(IllegalStateException("unreadable")).isOffline)
    }
}
