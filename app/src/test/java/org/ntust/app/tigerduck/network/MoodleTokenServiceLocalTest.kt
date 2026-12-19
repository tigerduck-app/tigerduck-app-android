package org.ntust.app.tigerduck.network

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.auth.PersistedStoredPasswordLatch
import org.ntust.app.tigerduck.network.moodle.MoodleSite
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

/**
 * [MoodleTokenService] in a debug build pointed at a local Moodle: it hands out the tokens injected
 * for that site, and asks nothing of anyone for them, posts no password anywhere and leaves the
 * stored NTUST pair as it was, which is current again once the override is cleared.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class MoodleTokenServiceLocalTest {

    private lateinit var latchPrefs: SharedPreferences
    private val tokens = Tokens()

    /** Every request the service makes; in local mode there are none. */
    private val requests = CopyOnWriteArrayList<String>()

    private val school = OkHttpClient.Builder().addInterceptor { chain ->
        requests += chain.request().url.host
        throw IOException("no request is made for a local Moodle's tokens")
    }.build()

    /** The stored NTUST pair, which local mode never writes. */
    private class Tokens : MoodleTokenPairStore {
        override var token: String? = NTUST_TOKEN
        override var privateToken: String? = NTUST_PRIVATE
        override var studentId: String? = STUDENT
        override var password: String? = PASSWORD
        var writes = 0

        override fun storeIfSignedIn(studentId: String, token: String, privateToken: String?): Boolean {
            writes++
            if (this.studentId != studentId) return false
            this.token = token
            this.privateToken = privateToken
            return true
        }
    }

    @Before
    fun setUp() {
        latchPrefs = RuntimeEnvironment.getApplication().getSharedPreferences("moodle-local-latch-test", Context.MODE_PRIVATE)
        latchPrefs.edit().clear().commit()
        MoodleSite.setLocalMoodle(MoodleSite.LocalMoodle.of(LOCAL, TOKEN, PRIVATE)!!)
    }

    @After
    fun backToNtust() = MoodleSite.setLocalMoodle(null)

    private fun TestScope.service(): MoodleTokenService {
        val latch = PersistedStoredPasswordLatch(latchPrefs, now = { NOW }) {
            val id = tokens.studentId
            val password = tokens.password
            if (id == null || password == null) null else id to password
        }
        return MoodleTokenService(
            clientFor = { school },
            tokenStore = tokens,
            passwordLatch = latch,
            scope = backgroundScope,
            now = { NOW },
        )
    }

    private fun assertNtustPairUntouched() {
        assertEquals(NTUST_TOKEN, tokens.token)
        assertEquals(NTUST_PRIVATE, tokens.privateToken)
        assertEquals(0, tokens.writes)
    }

    @Test
    fun `the local tokens are current, and renewing or obtaining one asks nothing of anyone`() = runTest(UnconfinedTestDispatcher()) {
        val service = service()

        assertEquals(TOKEN, service.currentToken())
        assertEquals(PRIVATE, service.currentPrivateToken())
        assertEquals(TOKEN, service.renewToken(TOKEN))
        assertEquals(TOKEN, service.renewToken(null))
        assertEquals(TOKEN, service.renewToken(NTUST_TOKEN))
        assertEquals(TOKEN, service.obtainToken(STUDENT, PASSWORD))
        assertTrue(service.fetchPrivateToken())
        assertFalse(service.tokenCameFromPost(TOKEN))

        assertEquals(emptyList<String>(), requests)
        assertNtustPairUntouched()
    }

    @Test
    fun `a local site given no private token has none, and fetching one asks nothing`() = runTest(UnconfinedTestDispatcher()) {
        MoodleSite.setLocalMoodle(MoodleSite.LocalMoodle.of(LOCAL, TOKEN, null)!!)
        val service = service()

        assertNull(service.currentPrivateToken())
        assertFalse(service.fetchPrivateToken())

        assertEquals(emptyList<String>(), requests)
        assertNtustPairUntouched()
    }

    @Test
    fun `the website sign-in walks nothing, so the browser takes the autologin key instead`() = runTest(UnconfinedTestDispatcher()) {
        val thrown = runCatching { service().signInToWebsite() }.exceptionOrNull()

        assertTrue(thrown.toString(), thrown is SsoSessionMissing)
        assertEquals(emptyList<String>(), requests)
        assertNtustPairUntouched()
    }

    @Test
    fun `cleared, NTUST's stored pair is current again as it was`() = runTest(UnconfinedTestDispatcher()) {
        val service = service()
        service.renewToken(null)
        service.obtainToken(STUDENT, PASSWORD)

        MoodleSite.setLocalMoodle(null)

        assertEquals(NTUST_TOKEN, service.currentToken())
        assertEquals(NTUST_PRIVATE, service.currentPrivateToken())
        assertTrue(service.fetchPrivateToken())
        assertEquals(emptyList<String>(), requests)
        assertNtustPairUntouched()
    }

    private companion object {
        const val LOCAL = "https://localhost:8443"
        const val TOKEN = "local-made-up"
        const val PRIVATE = "local-private-made-up"
        const val NTUST_TOKEN = "ntust-made-up"
        const val NTUST_PRIVATE = "ntust-private-made-up"
        const val STUDENT = "B11000000"
        const val PASSWORD = "made-up-password"
        const val NOW = 1_800_000_000_000L
    }
}
