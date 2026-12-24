package org.ntust.app.tigerduck.auth

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.ntust.app.tigerduck.network.MoodleWebserviceError
import org.ntust.app.tigerduck.network.PasswordNotSentException
import org.ntust.app.tigerduck.network.SsoFixtures
import org.ntust.app.tigerduck.util.JvmContext
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException

/**
 * The app-wide latch that keeps automatic sign-ins from posting a password the school refused
 * (https://github.com/tigerduck-app/tigerduck-app-android/issues/163), and the guard the
 * automatic Moodle token harvest runs under.
 */
class StoredPasswordLatchTest {

    private lateinit var prefs: SharedPreferences
    private var stored: Pair<String, String>? = "B00000000" to "old-password"

    @Before
    fun setUp() {
        prefs = JvmContext().getSharedPreferences("latch-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
    }

    private fun latch() = PersistedStoredPasswordLatch(prefs, now = { 1_800_000_000_000L }) { stored }

    @Test
    fun `a refusal latches with the school's message, and a later process still sees it`() {
        val latch = latch()

        latch.markRejected(latch.generation, "B00000000", "old-password", "  Wrong account or password  ")

        assertTrue(latch.isRejected)
        assertEquals("Wrong account or password", latch.rejection.value?.reason)
        val restarted = latch()
        assertTrue(restarted.isRejected)
        assertEquals("Wrong account or password", restarted.rejection.value?.reason)
    }

    @Test
    fun `the time of the last refusal is told while the school calls the password wrong, a later process included`() {
        val latch = latch()
        assertNull(latch.lastRefusedAtMs)
        // A lost answer is no word on the password.
        latch.markFailed(latch.generation, "B00000000", "old-password", PostFailure.NoAnswer())
        assertNull(latch.lastRefusedAtMs)

        latch.markRejected(latch.generation, "B00000000", "old-password", null)
        assertEquals(1_800_000_000_000L, latch.lastRefusedAtMs)
        assertEquals(1_800_000_000_000L, latch().lastRefusedAtMs)

        latch.clear()
        assertNull(latch.lastRefusedAtMs)
    }

    @Test
    fun `once the account has signed out, nothing holds`() {
        val latch = latch()
        latch.markRejected(latch.generation, "B00000000", "old-password", null)

        stored = null

        assertFalse(latch.isRejected)
        assertFalse(latch().isRejected)
    }

    @Test
    fun `nothing is latched on a fresh install`() {
        assertFalse(latch().isRejected)
    }

    @Test
    fun `clearing lifts it, in this process and the next`() {
        val latch = latch()
        latch.markRejected(latch.generation, "B00000000", "old-password", null)

        latch.clear()

        assertFalse(latch.isRejected)
        assertFalse(latch().isRejected)
    }

    @Test
    fun `a refusal that arrives after a clear latches nothing`() {
        val latch = latch()
        val before = latch.generation
        // The user signed in by hand while the automatic sign-in waited for its answer.
        latch.clear()

        latch.markRejected(before, "B00000000", "old-password", null)

        assertFalse(latch.isRejected)
    }

    @Test
    fun `a refusal of a password that is no longer the stored one latches nothing`() {
        val latch = latch()
        stored = "B00000000" to "new-password"

        latch.markRejected(latch.generation, "B00000000", "old-password", null)

        assertFalse(latch.isRejected)
    }

    @Test
    fun `a refusal after the account signed out, or for another student, latches nothing`() {
        val latch = latch()
        stored = null
        latch.markRejected(latch.generation, "B00000000", "old-password", null)
        assertFalse(latch.isRejected)

        stored = "B11111111" to "old-password"
        latch.markRejected(latch.generation, "B00000000", "old-password", null)
        assertFalse(latch.isRejected)
    }

    @Test
    fun `the student ID is compared as the sign-in normalizes it`() {
        val latch = latch()

        latch.markRejected(latch.generation, " b00000000 ", "old-password", null)

        assertTrue(latch.isRejected)
    }

    @Test
    fun `a refusal while one already holds keeps that one`() {
        val latch = latch()
        latch.markRejected(latch.generation, "B00000000", "old-password", "Wrong account or password")
        val first = latch.rejection.value

        latch.markRejected(latch.generation, "B00000000", "old-password", "Locked")

        // The banner closed for it stays closed.
        assertSame(first, latch.rejection.value)
        assertEquals("Wrong account or password", latch().rejection.value?.reason)
    }

    @Test
    fun `each refusal is its own, even with the same message`() {
        val latch = latch()
        latch.markRejected(latch.generation, "B00000000", "old-password", "Locked")
        val first = latch.rejection.value

        latch.clear()
        latch.markRejected(latch.generation, "B00000000", "old-password", "Locked")

        assertNotSame(first, latch.rejection.value)
    }

    @Test
    fun `an automatic harvest while latched posts nothing and fails as SSO's refusal`() = runTest {
        val latch = latch()
        latch.markRejected(latch.generation, "B00000000", "old-password", "Locked")
        var harvested = false

        val failure = runCatching {
            latch.guardAutomaticHarvest("B00000000", "old-password") { _ -> harvested = true }
        }.exceptionOrNull()

        assertFalse(harvested)
        assertTrue("got $failure", failure is MoodleWebserviceError.SsoLoginRejected)
        assertEquals("Locked", (failure as MoodleWebserviceError.SsoLoginRejected).reason)
    }

    @Test
    fun `an automatic harvest SSO refuses latches`() = runTest {
        val latch = latch()

        val failure = runCatching {
            latch.guardAutomaticHarvest("B00000000", "old-password") { posting ->
                posting.post { throw MoodleWebserviceError.SsoLoginRejected(SsoFixtures.WRONG_PASSWORD_LINE) }
            }
        }.exceptionOrNull()

        assertTrue("got $failure", failure is MoodleWebserviceError.SsoLoginRejected)
        assertEquals(SsoFixtures.WRONG_PASSWORD_LINE, latch.rejection.value?.reason)
    }

    /** A CAPTCHA, an expired form, a busy notice: no reason to ask for the password (#928). */
    @Test
    fun `an automatic harvest SSO keeps out without calling the password wrong is counted quietly`() = runTest {
        val latch = latch()

        val failure = runCatching {
            latch.guardAutomaticHarvest("B00000000", "old-password") { posting ->
                posting.post { throw MoodleWebserviceError.SsoLoginRejected(SsoFixtures.CAPTCHA_LINE) }
            }
        }.exceptionOrNull()

        assertTrue("got $failure", failure is MoodleWebserviceError.SignInNotAccepted)
        assertEquals(1, latch.refusals.value)
        assertNull(latch.rejection.value)
        val waiting = runCatching { latch.guardAutomaticHarvest("B00000000", "old-password") { _ -> "token" } }.exceptionOrNull()
        assertTrue("got $waiting", waiting is MoodleWebserviceError.SignInWaiting)
    }

    @Test
    fun `an automatic harvest whose answer to the password was lost is counted, quietly`() = runTest {
        val latch = latch()

        val failure = runCatching {
            latch.guardAutomaticHarvest("B00000000", "old-password") { posting ->
                posting.post { throw MoodleWebserviceError.TransientNetwork("timeout").apply { initCause(SocketTimeoutException("read")) } }
            }
        }.exceptionOrNull()

        assertTrue("got $failure", failure is PasswordSentFailure)
        assertEquals(1, latch.refusals.value)
        assertNull(latch.rejection.value)
    }

    @Test
    fun `an automatic harvest that never reached SSO with the password is not counted`() = runTest {
        val latch = latch()

        val _ = runCatching {
            latch.guardAutomaticHarvest("B00000000", "old-password") { posting ->
                posting.post { throw MoodleWebserviceError.TransientNetwork("refused").apply { initCause(PasswordNotSentException(ConnectException("refused"))) } }
            }
        }

        assertEquals(0, latch.refusals.value)
    }

    /** Once the password went out, any failure counts but a cancellation, whatever it is (#928). */
    @Test
    fun `an automatic harvest that fails in any other way once the password went out is counted`() = runTest {
        listOf(
            MoodleWebserviceError.SiteMaintenance(),
            MoodleWebserviceError.MalformedResponse("SSO sign-in redirect not followed"),
            MoodleWebserviceError.TransientNetwork("reset").apply { initCause(SSLException("Connection reset by peer")) },
            MoodleWebserviceError.TransientNetwork("refused").apply { initCause(ConnectException("refused on the way to SSO's answer")) },
        ).forEach { failure ->
            val latch = latch()
            latch.clear()

            val _ = runCatching {
                latch.guardAutomaticHarvest("B00000000", "old-password") { posting -> posting.post { throw failure } }
            }

            assertEquals("$failure", 1, latch.refusals.value)
            assertNull("$failure", latch.rejection.value)
        }
    }

    @Test
    fun `an automatic harvest called off after the post is not counted`() = runTest {
        val latch = latch()

        val _ = runCatching {
            latch.guardAutomaticHarvest("B00000000", "old-password") { posting ->
                posting.post { throw MoodleWebserviceError.TransientNetwork("io").apply { initCause(IOException("Canceled")) } }
            }
        }

        assertEquals(0, latch.refusals.value)
    }

    @Test
    fun `a refusal from a harvest that posted no password latches nothing`() = runTest {
        val latch = latch()

        val _ = runCatching {
            latch.guardAutomaticHarvest("B00000000", "old-password") { _ ->
                throw MoodleWebserviceError.SsoLoginRejected("Wrong password")
            }
        }

        assertNull(latch.rejection.value)
    }

    @Test
    fun `an automatic harvest that fails for another reason latches nothing`() = runTest {
        val latch = latch()

        val _ = runCatching {
            latch.guardAutomaticHarvest("B00000000", "old-password") { _ ->
                throw MoodleWebserviceError.TransientNetwork("timeout")
            }
        }

        assertNull(latch.rejection.value)
    }
}
