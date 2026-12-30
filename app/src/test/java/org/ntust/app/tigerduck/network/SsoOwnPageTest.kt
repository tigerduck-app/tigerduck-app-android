package org.ntust.app.tigerduck.network

import android.app.Application
import android.content.Context
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.auth.PersistedStoredPasswordLatch
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.CredentialManager
import org.ntust.app.tigerduck.debug.DebugFixtureStore
import org.ntust.app.tigerduck.debug.DemoModeInterceptor
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The school's sign-in at SSO's own page (tigerduck-app#1320): it shows the form only without a
 * session, so what it answers says whether the password is needed. Over the app's real jar.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SsoOwnPageTest {

    private val school = FakeSchool(PASSWORD)
    private lateinit var manager: NtustSessionManager
    private lateinit var latch: PersistedStoredPasswordLatch
    private lateinit var service: SsoLoginService

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = { name: String -> context.getSharedPreferences(name, Context.MODE_PRIVATE).also { it.edit().clear().commit() } }
        val credentials = CredentialManager(prefs("sso-own-page-credentials"))
        manager = NtustSessionManager(AppPreferences(context), DemoModeInterceptor(DebugFixtureStore(context)), credentials = { credentials })
        latch = PersistedStoredPasswordLatch(prefs("sso-own-page-latch"), now = { 1_800_000_000_000L }) { STUDENT to PASSWORD }
        service = SsoLoginService(manager, latch) { school.client(manager.client.cookieJar) }
    }

    private suspend fun renew() = service.ensureServiceLogin(OWN_PAGE, STUDENT, PASSWORD)

    @Test
    fun `a typed sign-in opens the page once and posts the password there`() = runBlocking {
        assertTrue(service.signIn(OWN_PAGE, STUDENT, PASSWORD))

        assertEquals(listOf("GET $SSO/", "POST $SSO/account/login", "GET $SSO/", "GET $SSO/Home/Index"), school.requests)
        assertTrue(manager.cookiesValid)
    }

    @Test
    fun `a renewal while the session lives is one request, with no password`() = runBlocking {
        service.signIn(OWN_PAGE, STUDENT, PASSWORD)
        school.requests.clear()

        assertTrue(renew())

        assertEquals(listOf("GET $SSO/"), school.requests)
        assertEquals(1, school.passwordPosts.size)
    }

    @Test
    fun `a renewal whose session is gone posts the password once`() = runBlocking {
        assertTrue(renew())

        assertEquals(1, school.passwordPosts.size)
        assertTrue(manager.cookiesValid)
    }

    @Test
    fun `a typed sign-in on a live session still checks the password`() = runBlocking {
        service.signIn(OWN_PAGE, STUDENT, PASSWORD)

        val failure = runCatching { service.signIn(OWN_PAGE, STUDENT, "mistyped") }.exceptionOrNull()

        assertTrue("got $failure", failure is SsoLoginError.LoginFailed)
        assertEquals(2, school.passwordPosts.size)
        assertFalse(manager.cookiesValid)
    }

    @Test
    fun `a wrong stored password comes back on the form and is latched, posted once`() = runBlocking {
        val refusing = FakeSchool("changed since")
        val service = SsoLoginService(manager, latch) { refusing.client(manager.client.cookieJar) }

        val failure = runCatching { service.ensureServiceLogin(OWN_PAGE, STUDENT, PASSWORD) }.exceptionOrNull()
        val _ = runCatching { service.ensureServiceLogin(OWN_PAGE, STUDENT, PASSWORD) }

        assertTrue("got $failure", failure is SsoLoginError.LoginFailed)
        assertEquals(1, refusing.passwordPosts.size)
        assertTrue(latch.isRejected)
    }

    @Test
    fun `a site signs itself in through SSO's session, with no password`() = runBlocking {
        service.signIn(OWN_PAGE, STUDENT, PASSWORD)

        assertTrue(service.ensureServiceLogin("https://${FakeSchool.SELECTION}/", STUDENT, PASSWORD))

        assertEquals(1, school.passwordPosts.size)
        val site = manager.client.cookieJar.loadForRequest("https://${FakeSchool.SELECTION}/".toHttpUrl())
        assertEquals(listOf(FakeSchool.SITE), site.map { it.name })
    }

    @Test
    fun `SSO taking the password is not undone by a home page that answers an error`() = runBlocking {
        for ((earlier, code) in listOf(404, 503, 429).withIndex()) {
            school.homeCode = code

            assertTrue("$code", service.signIn(OWN_PAGE, STUDENT, PASSWORD))
            assertTrue("$code", renew())

            assertEquals(earlier + 1, school.passwordPosts.size)
        }
    }

    @Test
    fun `a page that is neither the form nor the home page signs nothing in and gets no password`() = runBlocking {
        school.ownPage = "Closed for the night"

        val failure = runCatching { renew() }.exceptionOrNull()

        assertTrue("got $failure", failure is SsoLoginError.LoginFormNotFound)
        assertEquals(emptyList<String>(), school.passwordPosts)
        assertFalse(manager.cookiesValid)
    }

    @Test
    fun `the phone's device cookie goes along from the second sign-in on, whoever empties the jar`() = runBlocking {
        service.signIn(OWN_PAGE, STUDENT, PASSWORD)
        school.devices.clear()

        service.signIn(OWN_PAGE, STUDENT, PASSWORD)

        assertEquals(setOf<String?>("phone"), school.devices.toSet())
    }

    private companion object {
        const val STUDENT = "B00015999"
        const val PASSWORD = "made-up-password"
        const val OWN_PAGE = AuthService.SSO_SERVICE_URL
        val SSO = FakeSchool.SSO.host
    }
}
