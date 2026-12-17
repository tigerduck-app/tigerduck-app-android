package org.ntust.app.tigerduck.network

import android.content.Context
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.ntust.app.tigerduck.auth.PasswordSentFailure
import org.ntust.app.tigerduck.auth.PersistedStoredPasswordLatch
import org.ntust.app.tigerduck.auth.PostFailure
import org.ntust.app.tigerduck.auth.RetrySettlement
import org.ntust.app.tigerduck.auth.guardAutomaticHarvest
import org.ntust.app.tigerduck.auth.markRejected
import org.ntust.app.tigerduck.auth.retryStoredPasswordChain
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.debug.DebugFixtureStore
import org.ntust.app.tigerduck.debug.DemoModeInterceptor
import java.net.ConnectException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException
import java.util.concurrent.CopyOnWriteArrayList
import org.ntust.app.tigerduck.util.JvmContext

/**
 * [SsoLoginService] against hand-made school pages: an automatic sign-in the school refuses
 * latches, a latched one posts no password, and a sign-in the user types lifts the latch
 * (https://github.com/tigerduck-app/tigerduck-app-android/issues/163).
 */
class SsoLoginLatchTest {

    private lateinit var latch: PersistedStoredPasswordLatch
    private lateinit var service: SsoLoginService
    private lateinit var sessionManager: NtustSessionManager
    private var stored: Pair<String, String>? = STUDENT to PASSWORD
    private var clock = 1_800_000_000_000L

    /** Whether the school takes the password posted to it. */
    private var accepts = false

    /** Whether a visit to the service answers without the school's sign-in form. */
    private var visitPassesSso = false

    /** Runs as each visit to the service arrives, with how many came before it. */
    private var onVisit: (Int) -> Unit = {}

    /** The school's answer to the password's POST in place of [accepts]'s, or its failure. */
    private var onPost: ((Request) -> Response)? = null

    /** Answers to GETs of these addresses, ahead of the visits to the service. */
    private val pages = mutableMapOf<String, (Request) -> Response>()
    private var visits = 0
    private val posts = CopyOnWriteArrayList<String>()

    @Before
    fun setUp() {
        val context = JvmContext()
        val latchPrefs = context.getSharedPreferences("sso-latch-test", Context.MODE_PRIVATE)
        latchPrefs.edit().clear().commit()
        latch = PersistedStoredPasswordLatch(latchPrefs, now = { clock }) { stored }
        sessionManager = NtustSessionManager(AppPreferences(context), DemoModeInterceptor(DebugFixtureStore(context)))
        val school = OkHttpClient.Builder().addInterceptor { chain -> answer(chain.request()) }.build()
        service = SsoLoginService(sessionManager, latch) { school }
    }

    @Test
    fun `an automatic sign-in the school refuses latches with its message`() = runTest {
        val failure = runCatching { service.ensureServiceLogin(SERVICE, STUDENT, PASSWORD) }.exceptionOrNull()

        assertTrue("got $failure", failure is SsoLoginError.LoginFailed)
        assertEquals(REASON, (failure as SsoLoginError.LoginFailed).reason)
        assertEquals(1, posts.size)
        assertTrue(latch.isRejected)
        assertEquals(REASON, latch.rejection.value?.reason)
    }

    @Test
    fun `a latched automatic sign-in posts no password`() = runTest {
        latch.markRejected(latch.generation, STUDENT, PASSWORD, REASON)
        accepts = true

        val failure = runCatching { service.ensureServiceLogin(SERVICE, STUDENT, PASSWORD) }.exceptionOrNull()

        assertTrue("got $failure", failure is SsoLoginError.LoginFailed)
        assertEquals(REASON, (failure as SsoLoginError.LoginFailed).reason)
        assertEquals(emptyList<String>(), posts)
    }

    @Test
    fun `a refusal latched while an automatic sign-in is on its way to the form stops it`() = runTest {
        accepts = true
        // Another sign-in's refusal lands after this one's first look at the form.
        onVisit = { if (it == 1) latch.markRejected(latch.generation, STUDENT, PASSWORD, REASON) }

        val failure = runCatching { service.ensureServiceLogin(SERVICE, STUDENT, PASSWORD) }.exceptionOrNull()

        assertTrue("got $failure", failure is SsoLoginError.LoginFailed)
        assertEquals(emptyList<String>(), posts)
    }

    @Test
    fun `an automatic sign-in whose password a sign-in by hand replaced on the way posts nothing`() = runTest {
        accepts = true
        // A sign-in by hand stores a new password, and lifts the latch, after this one began.
        onVisit = {
            if (it == 1) {
                stored = STUDENT to "new-password"
                latch.clear()
            }
        }

        val failure = runCatching { service.ensureServiceLogin(SERVICE, STUDENT, PASSWORD) }.exceptionOrNull()

        assertTrue("got $failure", failure is SsoLoginError.AccountChanged)
        assertEquals(emptyList<String>(), posts)
        assertFalse(latch.isRejected)
    }

    @Test
    fun `an automatic sign-in with a password no longer stored posts nothing`() = runTest {
        accepts = true
        // Read before a sign-in by hand stored a new one.
        stored = STUDENT to "new-password"

        val failure = runCatching { service.ensureServiceLogin(SERVICE, STUDENT, PASSWORD) }.exceptionOrNull()

        assertTrue("got $failure", failure is SsoLoginError.AccountChanged)
        assertEquals(emptyList<String>(), posts)
    }

    @Test
    fun `a sign-in the user types posts despite the latch, which lifts only with the new password's store`() = runTest {
        latch.markRejected(latch.generation, STUDENT, PASSWORD, REASON)
        accepts = true

        assertTrue(service.signIn(SERVICE, STUDENT, "new-password"))

        assertEquals(1, posts.size)
        // The refused password is still the one stored: TypedAccountSignIn lifts the latch as
        // it stores the new one.
        assertTrue(latch.isRejected)
    }

    @Test
    fun `a sign-in the user types that the school refuses latches nothing`() = runTest {
        val failure = runCatching { service.signIn(SERVICE, STUDENT, PASSWORD) }.exceptionOrNull()

        assertTrue("got $failure", failure is SsoLoginError.LoginFailed)
        assertEquals(REASON, (failure as SsoLoginError.LoginFailed).reason)
        assertFalse(latch.isRejected)
    }

    @Test
    fun `an automatic sign-in the school accepts latches nothing`() = runTest {
        accepts = true

        assertTrue(service.ensureServiceLogin(SERVICE, STUDENT, PASSWORD))

        assertEquals(1, posts.size)
        assertFalse(latch.isRejected)
    }

    @Test
    fun `an automatic sign-in the school accepts once the wait is over ends the refusals`() = runTest {
        latch.markRejected(latch.generation, STUDENT, PASSWORD, REASON)
        clock += 10_000
        accepts = true

        assertTrue(service.ensureServiceLogin(SERVICE, STUDENT, PASSWORD))

        assertEquals(1, posts.size)
        assertEquals(0, latch.refusals.value)
        assertFalse(latch.isRejected)
    }

    @Test
    fun `a sign-in again empties the session before its visit, and leaves the refusals for the retry to settle`() = runTest {
        latch.markRejected(latch.generation, STUDENT, PASSWORD, REASON)
        clock += 10_000
        accepts = true
        sessionManager.markLoginSuccess()
        val sessionAtFirstVisit = mutableListOf<Long>()
        onVisit = { if (it == 0) sessionAtFirstVisit += sessionManager.loginTimestampMs }

        assertTrue(service.signInAgain(SERVICE, STUDENT, PASSWORD) { true })

        assertEquals(listOf(0L), sessionAtFirstVisit)
        assertEquals(1, posts.size)
        // The retry settles the count once the Moodle token step is through as well.
        assertEquals(1, latch.refusals.value)
    }

    @Test
    fun `a sign-in again still waits out a refusal's wait`() = runTest {
        latch.markRejected(latch.generation, STUDENT, PASSWORD, REASON)

        val failure = runCatching { service.signInAgain(SERVICE, STUDENT, PASSWORD) { true } }.exceptionOrNull()

        assertTrue("got $failure", failure is SsoLoginError.LoginFailed)
        assertEquals(0, posts.size)
    }

    /** Another automatic sign-in that held the lock first, and that the school took, settled it. */
    @Test
    fun `a sign-in again whose refusal is gone once it holds the lock keeps the session and posts nothing`() = runTest {
        sessionManager.markLoginSuccess()
        val session = sessionManager.loginTimestampMs

        assertTrue(service.signInAgain(SERVICE, STUDENT, PASSWORD) { false })

        assertEquals(session, sessionManager.loginTimestampMs)
        assertEquals(0, visits)
        assertEquals(0, posts.size)
    }

    /** Another automatic post was refused, and its wait started, while this one waited for the lock. */
    @Test
    fun `a sign-in again that must wait leaves the warm session as it was`() = runTest {
        sessionManager.markLoginSuccess()
        val session = sessionManager.loginTimestampMs
        latch.markRejected(latch.generation, STUDENT, PASSWORD, REASON)

        val failure = runCatching { service.signInAgain(SERVICE, STUDENT, PASSWORD) { true } }.exceptionOrNull()

        assertTrue("got $failure", failure is SsoLoginError.LoginFailed)
        assertEquals(session, sessionManager.loginTimestampMs)
        assertEquals(0, visits)
        assertEquals(0, posts.size)
    }

    /**
     * The school takes every post, and the Moodle token renewal is refused every time: the
     * retry's own yes from the school must not end the count, or each refused renewal starts it
     * again at the first step, and the retry posts every 10 seconds for good.
     */
    @Test
    fun `a retry the school takes but whose Moodle token renewal is refused still backs off`() = runTest {
        accepts = true
        latch.markRejected(latch.generation, STUDENT, PASSWORD, REASON)
        val gaps = mutableListOf<Long>()

        repeat(4) {
            val due = latch.retryAt()!!
            gaps += due - clock
            clock = due
            val settlement = RetrySettlement(latch, STUDENT, PASSWORD)
            retryStoredPasswordChain(
                signInToSchool = {
                    runCatching {
                        service.signInAgain(SERVICE, STUDENT, PASSWORD, settlement::schoolAccepted) { latch.refusals.value > 0 }
                    }.getOrDefault(false)
                },
                moodleTokenMissing = { true },
                renewMoodleToken = {
                    latch.guardAutomaticHarvest(STUDENT, PASSWORD) { posting ->
                        posting.post<Unit> { throw MoodleWebserviceError.SsoLoginRejected(REASON) }
                    }
                },
                settle = settlement::settle,
                signInToBackend = { true },
            )
        }

        assertEquals(listOf(10_000L, 60_000L, 300_000L, 21_600_000L), gaps)
    }

    @Test
    fun `a retry the school takes, with a Moodle token stored, ends the refusals before the backend`() = runTest {
        accepts = true
        latch.markRejected(latch.generation, STUDENT, PASSWORD, REASON)
        clock = latch.retryAt()!!
        val settlement = RetrySettlement(latch, STUDENT, PASSWORD)
        var refusalsAtBackend = -1

        assertTrue(
            retryStoredPasswordChain(
                signInToSchool = { service.signInAgain(SERVICE, STUDENT, PASSWORD, settlement::schoolAccepted) { latch.refusals.value > 0 } },
                moodleTokenMissing = { false },
                renewMoodleToken = {},
                settle = settlement::settle,
                signInToBackend = { refusalsAtBackend = latch.refusals.value; true },
            ),
        )

        assertEquals(0, refusalsAtBackend)
        assertFalse(latch.isRejected)
    }

    /** Another automatic post was refused after the school took the retry's, while its token step ran. */
    @Test
    fun `a retry does not settle a refusal counted after the school took its post`() = runTest {
        accepts = true
        latch.markRejected(latch.generation, STUDENT, PASSWORD, REASON)
        clock = latch.retryAt()!!
        val settlement = RetrySettlement(latch, STUDENT, PASSWORD)

        retryStoredPasswordChain(
            signInToSchool = { service.signInAgain(SERVICE, STUDENT, PASSWORD, settlement::schoolAccepted) { latch.refusals.value > 0 } },
            moodleTokenMissing = { true },
            // The token from a live session, no post; meanwhile another sign-in is refused.
            renewMoodleToken = { latch.markRejected(latch.generation, STUDENT, PASSWORD, REASON) },
            settle = settlement::settle,
            signInToBackend = { true },
        )

        assertTrue(latch.isRejected)
    }

    /** The service let the visit through after the jar was emptied, so no password went out. */
    @Test
    fun `a retry that posted no password settles nothing`() = runTest {
        latch.markRejected(latch.generation, STUDENT, PASSWORD, REASON)
        clock = latch.retryAt()!!
        visitPassesSso = true
        val settlement = RetrySettlement(latch, STUDENT, PASSWORD)

        retryStoredPasswordChain(
            signInToSchool = { service.signInAgain(SERVICE, STUDENT, PASSWORD, settlement::schoolAccepted) { latch.refusals.value > 0 } },
            moodleTokenMissing = { false },
            renewMoodleToken = {},
            settle = settlement::settle,
            signInToBackend = { true },
        )

        assertEquals(0, posts.size)
        assertTrue(latch.isRejected)
    }

    // --- What the school answers the password with (#928) ----------------------------------

    @Test
    fun `the school's real wrong-password answer, a 302 back to its form, is a wrong password with its line`() = runTest {
        onPost = { request -> respond(request, request.url.toString(), "", code = 302, location = "/") }
        pages[SSO_ROOT] = { request -> respond(request, SSO_ROOT, SsoFixtures.wrongPasswordPage) }

        val failure = runCatching { service.ensureServiceLogin(SERVICE, STUDENT, PASSWORD) }.exceptionOrNull()

        assertTrue("got $failure", failure is SsoLoginError.LoginFailed)
        assertEquals(SsoFixtures.WRONG_PASSWORD_LINE, (failure as SsoLoginError.LoginFailed).reason)
        assertEquals(1, posts.size)
        assertEquals(SsoFixtures.WRONG_PASSWORD_LINE, latch.rejection.value?.reason)
    }

    @Test
    fun `a sign-in page that does not say the password is wrong is counted quietly, and its wait is quiet`() = runTest {
        val captcha = SsoFixtures.wrongPasswordPage.replace(SsoFixtures.WRONG_PASSWORD_LINE, SsoFixtures.CAPTCHA_LINE)
        onPost = { request -> respond(request, LOGIN_URL, captcha) }

        val failure = runCatching { service.ensureServiceLogin(SERVICE, STUDENT, PASSWORD) }.exceptionOrNull()
        val waiting = runCatching { service.ensureServiceLogin(SERVICE, STUDENT, PASSWORD) }.exceptionOrNull()

        assertTrue("got $failure", failure is SsoLoginError.SignInNotAccepted)
        assertEquals(SsoFixtures.CAPTCHA_LINE, (failure as SsoLoginError.SignInNotAccepted).reason)
        assertTrue("got $waiting", waiting is SsoLoginError.SignInWaiting)
        assertEquals(1, posts.size)
        assertEquals(1, latch.refusals.value)
        assertNull(latch.rejection.value)
    }

    @Test
    fun `a sign-in page with no message at all is no wrong password either`() = runTest {
        onPost = { request -> respond(request, LOGIN_URL, LOGIN_PAGE) }

        val failure = runCatching { service.ensureServiceLogin(SERVICE, STUDENT, PASSWORD) }.exceptionOrNull()

        assertTrue("got $failure", failure is SsoLoginError.SignInNotAccepted)
        assertNull(latch.rejection.value)
        assertEquals(clock + 10_000, latch.retryAt())
    }

    @Test
    fun `a sign-in the user types is refused with whatever the school says`() = runTest {
        onPost = { request -> respond(request, LOGIN_URL, LOGIN_PAGE) }

        val failure = runCatching { service.signIn(SERVICE, STUDENT, PASSWORD) }.exceptionOrNull()

        assertTrue("got $failure", failure is SsoLoginError.LoginFailed)
        assertEquals(0, latch.refusals.value)
    }

    @Test
    fun `an answer lost after the password went out is counted, quietly, and its waits stop at 5 minutes`() = runTest {
        onPost = { request ->
            request.received()
            throw SocketTimeoutException("timeout")
        }
        val waits = mutableListOf<Long>()

        repeat(5) {
            val failure = runCatching { service.ensureServiceLogin(SERVICE, STUDENT, PASSWORD) }.exceptionOrNull()
            assertTrue("got $failure", failure is PasswordSentFailure)
            waits += latch.retryAt()!! - clock
            clock = latch.retryAt()!!
        }

        assertEquals(listOf(10_000L, 60_000L, 300_000L, 300_000L, 300_000L), waits)
        assertEquals(5, posts.size)
        assertNull(latch.rejection.value)
    }

    @Test
    fun `a connection refused before the password left counts for nothing`() = runTest {
        onPost = { throw ConnectException("refused") }

        val _ = runCatching { service.ensureServiceLogin(SERVICE, STUDENT, PASSWORD) }

        assertEquals(0, latch.refusals.value)
        assertFalse(latch.postMustWait())
    }

    /** Where it failed decides, not what it is: the password went out before this connection did. */
    @Test
    fun `a connection refused on the way to SSO's answer, after the password went out, is counted`() = runTest {
        onPost = { request -> request.received().let { respond(request, request.url.toString(), "", code = 302, location = "/") } }
        pages[SSO_ROOT] = { throw ConnectException("refused") }

        val _ = runCatching { service.ensureServiceLogin(SERVICE, STUDENT, PASSWORD) }

        assertEquals(1, latch.refusals.value)
        assertNull(latch.rejection.value)
    }

    @Test
    fun `a TLS failure after the password went out is counted as a lost answer`() = runTest {
        onPost = { request ->
            request.received()
            throw SSLException("Connection reset by peer")
        }

        val _ = runCatching { service.ensureServiceLogin(SERVICE, STUDENT, PASSWORD) }

        assertEquals(1, latch.refusals.value)
        assertEquals(clock + 10_000, latch.retryAt())
    }

    @Test
    fun `an answer to the password the sign-in cannot follow is counted as a lost answer`() = runTest {
        // A redirect off HTTPS, which the form's answer is never followed to.
        onPost = { request -> request.received().let { respond(request, request.url.toString(), "", code = 302, location = "http://ssoam2.ntust.edu.tw/") } }

        val failure = runCatching { service.ensureServiceLogin(SERVICE, STUDENT, PASSWORD) }.exceptionOrNull()

        assertTrue("got $failure", (failure as? PasswordSentFailure)?.cause is SsoLoginError.InvalidResponse || failure is SsoLoginError.InvalidResponse)
        assertEquals(1, latch.refusals.value)
    }

    // --- A failure status to the password is never SSO taking it (#928) ---------------------

    @Test
    fun `a 400 or a 403 with SSO's form and the wrong-password line is a wrong password`() = runTest {
        listOf(400, 403).forEach { code ->
            latch.clear()
            onPost = { request -> respond(request, LOGIN_URL, SsoFixtures.wrongPasswordPage, code = code) }

            val failure = runCatching { service.ensureServiceLogin(SERVICE, STUDENT, PASSWORD) }.exceptionOrNull()

            assertTrue("$code: got $failure", failure is SsoLoginError.LoginFailed)
            assertEquals(SsoFixtures.WRONG_PASSWORD_LINE, latch.rejection.value?.reason)
            assertEquals(1, latch.refusals.value)
        }
    }

    @Test
    fun `a 400 or a 403 with SSO's form and any other message is counted quietly`() = runTest {
        val captcha = SsoFixtures.wrongPasswordPage.replace(SsoFixtures.WRONG_PASSWORD_LINE, SsoFixtures.CAPTCHA_LINE)
        listOf(400, 403).forEach { code ->
            latch.clear()
            onPost = { request -> respond(request, LOGIN_URL, captcha, code = code) }

            val failure = runCatching { service.ensureServiceLogin(SERVICE, STUDENT, PASSWORD) }.exceptionOrNull()

            assertTrue("$code: got $failure", failure is SsoLoginError.SignInNotAccepted)
            assertNull(latch.rejection.value)
            assertEquals(1, latch.refusals.value)
        }
    }

    /** An expired form's 400, a 403 page: no form, and no taking of the password either. */
    @Test
    fun `a 400 or a 403 without SSO's form is counted quietly, and signs nothing in`() = runTest {
        listOf(400, 403).forEach { code ->
            latch.clear()
            posts.clear()
            sessionManager.invalidateSession()
            onPost = { request -> respond(request, SSO_ROOT, "<html><body>Bad Request</body></html>", code = code) }

            val failure = runCatching { service.ensureServiceLogin(SERVICE, STUDENT, PASSWORD) }.exceptionOrNull()

            assertEquals(SsoLoginError.HttpStatus(code), failure)
            assertEquals("$code: counted", 1, latch.refusals.value)
            assertEquals(clock + 10_000, latch.retryAt())
            assertNull(latch.rejection.value)
            assertEquals("$code: no bridge on", 1, posts.size)
            assertFalse("$code: not signed in", sessionManager.cookiesValid)
        }
    }

    @Test
    fun `a sign-in the user types that gets a 400 without SSO's form signs nothing in`() = runTest {
        onPost = { request -> respond(request, SSO_ROOT, "<html><body>Bad Request</body></html>", code = 400) }

        val failure = runCatching { service.signIn(SERVICE, STUDENT, PASSWORD) }.exceptionOrNull()

        assertEquals(SsoLoginError.HttpStatus(400), failure)
        assertFalse(sessionManager.cookiesValid)
        assertEquals(0, latch.refusals.value)
    }

    @Test
    fun `a 429 to the password waits no less than its Retry-After`() = runTest {
        onPost = { request -> request.received().let { respond(request, request.url.toString(), "", code = 429, retryAfter = "900") } }

        val _ = runCatching { service.ensureServiceLogin(SERVICE, STUDENT, PASSWORD) }

        assertEquals(1, latch.refusals.value)
        assertEquals(clock + 900_000, latch.retryAt())
        assertNull(latch.rejection.value)
    }

    /**
     * SSO took the password and handed the sign-in on; the service itself then failed. That is the
     * service's failure, not the password's: nothing is counted, a wait from before ends, and no
     * retry of the stored password follows to post it again while the service is down.
     */
    @Test
    fun `a service that fails after SSO took the password counts nothing, and ends the wait before`() = runTest {
        latch.markFailed(latch.generation, STUDENT, PASSWORD, PostFailure.NoAnswer())
        clock = latch.retryAt()!!
        onPost = { request ->
            request.received()
            if (request.url.host == SSO_HOST) {
                respond(request, CALLBACK_URL, BRIDGE_PAGE)
            } else {
                respond(request, request.url.toString(), "<html>Service Unavailable</html>", code = 503)
            }
        }

        val failure = runCatching { service.ensureServiceLogin(SERVICE, STUDENT, PASSWORD) }.exceptionOrNull()

        assertEquals(SsoLoginError.HttpStatus(503), failure)
        assertEquals(listOf(LOGIN_POST, BRIDGE_TARGET), posts.toList())
        assertEquals(0, latch.refusals.value)
        assertFalse(latch.postMustWait())
    }

    @Test
    fun `a server error answering the password is counted as a lost answer`() = runTest {
        onPost = { request -> request.received().let { respond(request, request.url.toString(), "<html>Service Unavailable</html>", code = 503) } }

        val failure = runCatching { service.ensureServiceLogin(SERVICE, STUDENT, PASSWORD) }.exceptionOrNull()

        assertTrue("got $failure", (failure as? PasswordSentFailure)?.cause is SsoLoginError.HttpStatus)
        assertEquals(1, latch.refusals.value)
        assertNull(latch.rejection.value)
    }

    @Test
    fun `a 429 on the way to the form is the school saying not now, with its Retry-After, and posts nothing`() = runTest {
        pages[SERVICE] = { request -> respond(request, SERVICE, "", code = 429, retryAfter = "120") }

        val failure = runCatching { service.ensureServiceLogin(SERVICE, STUDENT, PASSWORD) }.exceptionOrNull()

        assertEquals(SsoLoginError.HttpStatus(429, 120_000L), failure)
        assertTrue(isTransientFailure(failure!!))
        assertEquals(emptyList<String>(), posts)
        assertEquals(0, latch.refusals.value)
    }

    /** As the school reads the form: its body, which carries the password, has gone out. */
    private fun Request.received() {
        body?.writeTo(Buffer())
    }

    private fun respond(
        request: Request,
        url: String,
        html: String,
        code: Int = 200,
        location: String? = null,
        retryAfter: String? = null,
    ): Response = Response.Builder()
        .request(request.newBuilder().url(url).build())
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message("answer")
        .apply { location?.let { header("Location", it) } }
        .apply { retryAfter?.let { header("Retry-After", it) } }
        .body(html.toResponseBody("text/html; charset=utf-8".toMediaType()))
        .build()

    private fun answer(request: Request): Response {
        if (request.method == "POST") onPost?.let { posting ->
            posts += request.url.toString()
            return posting(request)
        }
        if (request.method == "GET") pages[request.url.toString()]?.let { return it(request) }
        val (url, html) = when {
            request.method == "POST" -> {
                posts += request.url.toString()
                if (accepts) SERVICE to SERVICE_PAGE else LOGIN_URL to LOGIN_PAGE_REFUSED
            }
            // Every visit to the service lands on the school's sign-in form, unless the service
            // answers without one.
            else -> {
                onVisit(visits++)
                if (visitPassesSso) SERVICE to SERVICE_PAGE else LOGIN_URL to LOGIN_PAGE
            }
        }
        return Response.Builder()
            // As if OkHttp had followed the redirect to it.
            .request(request.newBuilder().url(url).build())
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(html.toResponseBody("text/html; charset=utf-8".toMediaType()))
            .build()
    }

    private companion object {
        const val STUDENT = "B00000000"
        const val PASSWORD = "old-password"
        const val SERVICE = "https://courseselection.ntust.edu.tw/"
        const val LOGIN_URL = "https://ssoam2.ntust.edu.tw/account/login?ReturnUrl=%2Fconnect"
        const val REASON = SsoFixtures.WRONG_PASSWORD_LINE

        val LOGIN_PAGE = """
            <html><body>
            <form id="loginForm" action="/account/login" method="post">
              <input type="hidden" name="__RequestVerificationToken" value="made-up-token" />
              <input type="text" name="Username" />
              <input type="password" name="Password" />
            </form>
            </body></html>
        """.trimIndent()

        val LOGIN_PAGE_REFUSED = LOGIN_PAGE.replace(
            "<form",
            """<div class="validation-summary-errors"><ul><li>$REASON</li></ul></div><form""",
        )

        const val SSO_ROOT = "https://ssoam2.ntust.edu.tw/"
        const val SSO_HOST = "ssoam2.ntust.edu.tw"
        const val LOGIN_POST = "https://ssoam2.ntust.edu.tw/account/login"
        const val CALLBACK_URL = "https://ssoam2.ntust.edu.tw/connect/authorize/callback?client_id=courseselection"
        const val BRIDGE_TARGET = "https://courseselection.ntust.edu.tw/signin-oidc"

        /** SSO's answer to a password it took: the form that hands the sign-in on to the service. */
        val BRIDGE_PAGE = """
            <html><body onload="document.forms[0].submit()">
            <form method="post" action="$BRIDGE_TARGET">
              <input type="hidden" name="code" value="made-up-code" />
              <input type="hidden" name="state" value="made-up-state" />
              <input type="hidden" name="iss" value="https://ssoam2.ntust.edu.tw" />
            </form>
            </body></html>
        """.trimIndent()

        const val SERVICE_PAGE = "<html><body>Course selection</body></html>"
    }
}
