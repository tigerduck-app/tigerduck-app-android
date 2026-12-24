package org.ntust.app.tigerduck.network

import android.content.Context
import dagger.Lazy
import okhttp3.Cookie
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.ntust.app.tigerduck.auth.session.SignOutReason
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.CredentialManager
import org.ntust.app.tigerduck.debug.DebugFixtureStore
import org.ntust.app.tigerduck.debug.DemoModeInterceptor
import org.ntust.app.tigerduck.util.JvmContext

/** The school's device cookie in the app's shared jar: it names the phone, so it outlives the session (#994). */
class SsoDeviceCookieTest {

    private val context = JvmContext()
    private val prefs = AppPreferences(context)
    private val fixtures = DebugFixtureStore(context)
    private val credentialPrefs = context.getSharedPreferences("sso-device-jar-test", Context.MODE_PRIVATE)
    private val sso = "https://ssoam2.ntust.edu.tw/account/login".toHttpUrl()
    private val moodle = "https://moodle2.ntust.edu.tw/".toHttpUrl()

    @Before
    fun setUp() {
        credentialPrefs.edit().clear().commit()
        fixtures.demoMode = false
    }

    /** The jar as a start of the app has it, over what the phone stored. */
    private fun started(credentials: Lazy<CredentialManager> = CredentialManager(credentialPrefs).let { Lazy { it } }) =
        NtustSessionManager(prefs, DemoModeInterceptor(fixtures), credentials = credentials)

    private fun NtustSessionManager.answered(url: HttpUrl, vararg headers: String) =
        client.cookieJar.saveFromResponse(url, headers.mapNotNull { Cookie.parse(url, it) })

    private fun NtustSessionManager.sent(url: HttpUrl = sso) = client.cookieJar.loadForRequest(url).associate { it.name to it.value }

    @Test
    fun `it outlives every emptying of the jar, and the session does not`() {
        val emptied = mapOf<String, (NtustSessionManager) -> Unit>(
            "a sign-in" to { it.invalidateSession() },
            "a sign-out" to { it.signOut() },
            "one host's" to { it.dropCookies(sso.host) },
            "a restart" to { },
        )
        for ((how, empty) in emptied) {
            val manager = started()
            manager.answered(sso, SESSION, device("one"))
            empty(manager)
            val after = if (how == "a restart") started() else manager
            assertEquals(how, mapOf(NAME to "one"), after.sent())
        }
    }

    @Test
    fun `it goes beside the session's cookies, once, and to no other host`() {
        val manager = started()
        manager.answered(moodle, "MoodleSession=m; Path=/; Secure")
        manager.answered(sso, SESSION, device("one"))

        assertEquals(listOf("AuthServer", NAME), manager.client.cookieJar.loadForRequest(sso).map { it.name })
        assertEquals(mapOf("MoodleSession" to "m"), manager.sent(moodle))
        assertTrue(manager.sent("http://ssoam2.ntust.edu.tw/".toHttpUrl()).none { it.key == NAME })
    }

    @Test
    fun `a new value during a sign-in wins over the kept one once the jar is emptied`() {
        started().answered(sso, device("old"))
        val manager = started()
        assertEquals("old", manager.sent()[NAME])

        manager.answered(sso, SESSION, device("new"))
        manager.invalidateSession()

        assertEquals("new", manager.sent()[NAME])
        assertEquals("new", started().sent()[NAME])
    }

    @Test
    fun `a jar that holds it alone is no session`() {
        val manager = started()
        manager.markLoginSuccess()
        manager.answered(sso, device("one"))
        assertFalse(manager.cookiesValid)

        manager.answered(sso, SESSION)
        assertTrue(manager.cookiesValid)

        manager.invalidateSession()
        manager.markLoginSuccess()
        assertFalse(manager.cookiesValid)
    }

    @Test
    fun `another host's cookie of that name is kept nowhere`() {
        val manager = started()
        manager.answered(moodle, device("x"))

        assertTrue(manager.sent(moodle).isEmpty())
        assertTrue(manager.sent().isEmpty())
    }

    @Test
    fun `a full reset's wipe removes it, from memory too`() {
        val credentials = CredentialManager(credentialPrefs)
        val manager = started { credentials }
        manager.answered(sso, device("one"))

        credentials.clearAll(SignOutReason.FULL_RESET)

        assertTrue(manager.sent().isEmpty())
        assertTrue(started().sent().isEmpty())
        assertTrue(credentialPrefs.all.isEmpty())
    }

    @Test
    fun `a credential store that cannot be opened leaves the jar as it was before the cookie was kept`() {
        val manager = started { throw SecurityException("made-up keystore failure") }

        manager.answered(sso, SESSION, device("one"))

        assertEquals("s", manager.sent()["AuthServer"])
    }

    @Test
    fun `the store is opened by the first request to SSO, not with the jar nor for another site`() {
        var opened = 0
        val manager = started { opened++; CredentialManager(credentialPrefs) }
        manager.answered(moodle, "MoodleSession=m; Path=/; Secure")
        manager.sent(moodle)
        manager.invalidateSession()
        assertFalse(manager.cookiesValid)
        assertEquals(0, opened)

        manager.sent()
        assertEquals(1, opened)
    }

    @Test
    fun `the demo's requests never reach the cookie`() {
        started().answered(sso, device("one"))
        var opened = 0
        val manager = started { opened++; CredentialManager(credentialPrefs) }
        fixtures.demoMode = true

        val refused = runCatching { manager.client.newCall(Request.Builder().url(sso).build()).execute() }

        assertTrue(refused.exceptionOrNull() is DemoModeRefused)
        assertEquals("neither sent nor stored", 0, opened)
    }

    private companion object {
        const val NAME = "__Host-sso_device"
        const val SESSION = "AuthServer=s; Path=/; Secure; HttpOnly"
        fun device(value: String) = "$NAME=$value; Max-Age=31536000; Path=/; Secure; HttpOnly"
    }
}

private typealias DemoModeRefused = org.ntust.app.tigerduck.debug.DemoModeRefusedException
