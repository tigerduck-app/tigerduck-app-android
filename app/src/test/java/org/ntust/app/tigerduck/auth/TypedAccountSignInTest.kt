package org.ntust.app.tigerduck.auth

import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.ntust.app.tigerduck.auth.AuthTokenManager.SignInAttempt
import org.ntust.app.tigerduck.auth.session.AccountSession
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.debug.DebugFixtureStore
import org.ntust.app.tigerduck.debug.DemoModeInterceptor
import org.ntust.app.tigerduck.network.NtustSessionManager
import org.ntust.app.tigerduck.network.SsoLoginError
import org.ntust.app.tigerduck.network.SsoLoginService
import org.ntust.app.tigerduck.util.JvmContext

/**
 * The sign-in with a password the user typed, against hand-made school pages, while the school's
 * refusal of the stored password is latched: the latch lifts only together with the store of the
 * new password, whenever the sign-in is cancelled, and nothing is signed in to the library: each
 * account signs in by itself.
 */
class TypedAccountSignInTest {

    private lateinit var latch: PersistedStoredPasswordLatch
    private lateinit var school: SsoLoginService
    private var stored: Pair<String, String>? = STUDENT to OLD_PASSWORD

    /** Whether the school takes the password posted to it. */
    private var accepts = true

    /** Runs as the school gets the password, before its answer. */
    private var onPost: () -> Unit = {}

    /** Whether the refusal still held when the new password was stored, once one was. */
    private var latchedAtStore: Boolean? = null

    /** Every school request, as its method. */
    private val requests = mutableListOf<String>()

    /** The steps of the sign-in, in order. */
    private val steps = mutableListOf<String>()

    /** What must hold before the account shows as signed in. */
    private var prepare: suspend () -> Unit = {}

    /** The sign-in [prepare] ran under. */
    private var preparedUnder: SignIn? = null

    /** What runs once the account shows: the Moodle token and the backend login. */
    private var rest: suspend () -> Unit = {}

    /** How often the sign-in said the account shows as signed in. */
    private var told = 0

    /** The steps done when it said so, the first time. */
    private var toldAfter: List<String>? = null

    /** Runs as the demo account signs in on the device, before it goes on. */
    private var onDemo: () -> Unit = {}

    /** Runs with the demo on, as its data is written. */
    private var onDemoWrite: () -> Unit = {}

    /** The sign-outs that ran. */
    private var signOuts = 0
    private var shownUnderLock: Boolean? = null
    private val accountLock = Any()
    private var signedIn = false

    /** The school session whose wipe a sign-in waits for. */
    private val session = AccountSession(SignInSeries(), CoroutineScope(SupervisorJob()))

    /** Runs as the stored account is signed out, in place of the wipe it starts. */
    private var onLeave: () -> Unit = { session.open() }

    /** Runs as the sign-out of the stored account reaches the main thread, before it asks anything. */
    private var beforeLeave: () -> Unit = {}

    /** Runs as the sign-in asks whether these are the demo account's credentials. */
    private var onDemoCheck: () -> Unit = {}

    /** Whether each clearing the sign-in owed was marked under the lock a sign-out ends it under. */
    private val owedUnderLock = mutableListOf<Boolean>()

    /** What AuthService.logout does to what the sign-in reads and writes. */
    private fun signOut() {
        synchronized(accountLock) {
            stored = null
            signOuts++
            session.signIns.end()
        }
        latch.clear()
        signedIn = false
    }

    @Before
    fun setUp() {
        val context = JvmContext()
        val latchPrefs = context.getSharedPreferences("typed-sign-in-test", Context.MODE_PRIVATE)
        latchPrefs.edit().clear().commit()
        latch = PersistedStoredPasswordLatch(latchPrefs, now = { 1_800_000_000_000L }) { stored }
        latch.markRejected(latch.generation, STUDENT, OLD_PASSWORD, "Wrong account or password")
        val sessionManager = NtustSessionManager(AppPreferences(context), DemoModeInterceptor(DebugFixtureStore(context)))
        val client = OkHttpClient.Builder().addInterceptor { chain -> answer(chain.request()) }.build()
        school = SsoLoginService(sessionManager, latch) { client }
    }

    private fun typedSignIn() = TypedAccountSignIn(
        schoolSignIn = { studentId, password -> school.signIn(SERVICE, studentId, password) },
        signInInteractively = { signIn -> signIn(session.signIns.current) == SignInAttempt.SIGNED_IN },
        awaitOpen = { session.awaitOpen() },
        currentSignIn = { session.signIns.current },
        accountLock = accountLock,
        storedStudentId = { stored?.first },
        writeAccount = { studentId, password ->
            latchedAtStore = latch.rejection.value != null
            stored = studentId to password
            steps += "store"
        },
        latch = latch,
        // As AuthService's: asked on the main thread, where every sign-out runs.
        leaveStoredAccount = { signIn ->
            beforeLeave()
            signIn.isCurrent.also { stands ->
                if (stands) {
                    steps += "leave"
                    synchronized(accountLock) { session.signIns.end() }
                    signOut()
                    onLeave()
                }
            }
        },
        isDemoAccount = { _, password ->
            onDemoCheck()
            password == DEMO_PASSWORD
        },
        enterDemo = { from ->
            steps += "demo"
            onDemo()
            session.startDemo(from) {}.also { onDemoWrite() }
        },
        accountChanging = {
            steps += "owed"
            owedUnderLock += Thread.holdsLock(accountLock)
        },
        markSignedIn = { signIn ->
            shownUnderLock = Thread.holdsLock(accountLock)
            if (signIn.isCurrent) {
                signedIn = true
                steps += "shown"
            }
            signIn.isCurrent
        },
    )

    private suspend fun signIn(password: String = NEW_PASSWORD) = typedSignIn().signIn(
        STUDENT,
        password,
        prepareSignedIn = { signIn ->
            steps += "prepare"
            preparedUnder = signIn
            prepare()
        },
        onShown = {
            told++
            if (toldAfter == null) toldAfter = steps.toList()
        },
    ) { _, _ ->
        steps += "rest"
        rest()
        SignInAttempt.SIGNED_IN
    }

    // The page moves on when told, while the rest of the sign-in still runs.

    @Test
    fun `the sign-in says the account shows before the rest of it runs, and says it once`() = runTest {
        val restStarted = CompletableDeferred<Unit>()
        val restGoesOn = CompletableDeferred<Unit>()
        // The Moodle token's harvest, stalled.
        rest = {
            restStarted.complete(Unit)
            restGoesOn.await()
        }
        val signingIn = async { signIn() }
        restStarted.await()

        assertEquals("told while the rest is stalled", 1, told)
        assertEquals(listOf("owed", "store", "prepare", "shown"), toldAfter)
        assertTrue(signedIn)

        restGoesOn.complete(Unit)
        assertEquals(TypedAccountSignIn.Outcome.SIGNED_IN, signingIn.await())
        assertEquals(1, told)
    }

    @Test
    fun `a sign-in the school refuses never says it signed in`() = runTest {
        accepts = false

        val _ = runCatching { signIn() }

        assertEquals(0, told)
    }

    @Test
    fun `a sign-out as the school answers keeps the sign-in from saying it signed in`() = runTest {
        onPost = { signOut() }

        assertEquals(TypedAccountSignIn.Outcome.NOT_SIGNED_IN, signIn())

        assertEquals(0, told)
    }

    @Test
    fun `a sign-out before the account shows keeps the sign-in from saying it signed in`() = runTest {
        prepare = { signOut() }

        assertEquals(TypedAccountSignIn.Outcome.NOT_SIGNED_IN, signIn())

        assertEquals(0, told)
    }

    @Test
    fun `the demo account says it signed in once, as it shows`() = runTest {
        assertEquals(TypedAccountSignIn.Outcome.DEMO, signIn(password = DEMO_PASSWORD))

        assertEquals(1, told)
        assertEquals(listOf("owed", "demo", "store", "prepare", "shown"), toldAfter)
    }

    @Test
    fun `a sign-out while the demo account signs in keeps it from saying it signed in`() = runTest {
        onDemo = { signOut() }

        assertEquals(TypedAccountSignIn.Outcome.NOT_SIGNED_IN, signIn(password = DEMO_PASSWORD))

        assertEquals(0, told)
    }

    @Test
    fun `the refusal holds until the new password is stored, and lifts with it`() = runTest {
        val outcome = signIn()

        assertEquals(TypedAccountSignIn.Outcome.SIGNED_IN, outcome)
        assertEquals("nothing lifted it before the new password was stored", true, latchedAtStore)
        assertEquals(STUDENT to NEW_PASSWORD, stored)
        assertFalse(latch.isRejected)
    }

    @Test
    fun `the account shows as signed in holding no lock a sign-out takes`() = runTest {
        // A page on the main thread runs in the telling.
        signIn()

        assertEquals(false, shownUnderLock)
    }

    @Test
    fun `a sign-in cancelled after the school took the password keeps it, with no refusal held`() = runTest {
        val prepareStarted = CompletableDeferred<Unit>()
        // The step before the account shows, which the user leaves before it is done.
        prepare = {
            prepareStarted.complete(Unit)
            awaitCancellation()
        }
        val job = launch { signIn() }
        prepareStarted.await()

        job.cancelAndJoin()

        assertEquals(STUDENT to NEW_PASSWORD, stored)
        assertFalse(latch.isRejected)
    }

    @Test
    fun `a sign-in cancelled while the school answers keeps the old password and its refusal`() = runTest {
        lateinit var job: Job
        // The user leaves while the school is still answering.
        onPost = { job.cancel() }
        job = launch { signIn() }

        job.join()

        assertEquals(STUDENT to OLD_PASSWORD, stored)
        assertNotNull(latch.rejection.value)
        assertTrue(latch.isRejected)
    }

    @Test
    fun `a sign-in the school refuses stores nothing and keeps the refusal`() = runTest {
        accepts = false

        val failure = runCatching { signIn() }.exceptionOrNull()

        assertTrue("got $failure", failure is SsoLoginError.LoginFailed)
        assertEquals(STUDENT to OLD_PASSWORD, stored)
        assertTrue(latch.isRejected)
        assertEquals("no account change, so no clearing owed", emptyList<String>(), steps)
    }

    @Test
    fun `a school sign-in signs nothing in to the library, and shows the account after the store`() = runTest {
        signIn()

        // The browser's clearing is owed before the new account reaches disk.
        assertEquals(listOf("owed", "store", "prepare", "shown", "rest"), steps)
    }

    @Test
    fun `another student's sign-in signs the stored one out once the school accepts, then stores`() = runTest {
        stored = OTHER_STUDENT to OLD_PASSWORD
        signedIn = true
        var sameStudentSeen: Boolean? = null
        onPost = { steps += "school" }

        val outcome = typedSignIn().signIn(STUDENT, NEW_PASSWORD, prepareSignedIn = { steps += "prepare" }) { _, sameStudent ->
            sameStudentSeen = sameStudent
            SignInAttempt.SIGNED_IN
        }

        assertEquals(TypedAccountSignIn.Outcome.SIGNED_IN, outcome)
        assertEquals(STUDENT to NEW_PASSWORD, stored)
        assertEquals("one sign-out ran", 1, signOuts)
        assertTrue("the second student shows", signedIn)
        assertEquals(false, sameStudentSeen)
        assertEquals(listOf("school", "leave", "owed", "store", "prepare", "shown"), steps)
    }

    @Test
    fun `a sign-out reaching the main thread before the stored student is left stops the sign-in`() = runTest {
        stored = OTHER_STUDENT to OLD_PASSWORD
        // The user signs out, and its wipe is done, as this sign-in's sign-out waits its turn.
        beforeLeave = {
            signOut()
            session.open()
        }

        assertEquals(TypedAccountSignIn.Outcome.NOT_SIGNED_IN, signIn())

        assertEquals("nothing stored", null, stored)
        assertEquals("the sign-out that came first, and no other", 1, signOuts)
        assertEquals(0, told)
        assertFalse(signedIn)
    }

    @Test
    fun `a sign-out reaching the main thread before the stored student is left keeps the demo from owing a clearing`() = runTest {
        stored = OTHER_STUDENT to OLD_PASSWORD
        beforeLeave = {
            signOut()
            session.open()
        }

        assertEquals(TypedAccountSignIn.Outcome.NOT_SIGNED_IN, signIn(password = DEMO_PASSWORD))

        // A clearing owed by a sign-in that went nowhere is one no clearing ever settles.
        assertEquals(emptyList<String>(), steps)
        assertEquals(1, signOuts)
    }

    @Test
    fun `the demo owes its clearing under the lock a sign-out ends it under, as the school sign-in does`() = runTest {
        // Off the main thread, a sign-out ending the sign-in between a look and the mark would
        // leave a mark newer than its own clearing, which settles only the marks made before it.
        assertEquals(TypedAccountSignIn.Outcome.DEMO, signIn(password = DEMO_PASSWORD))
        assertEquals(TypedAccountSignIn.Outcome.SIGNED_IN, signIn())

        assertEquals(listOf(true, true), owedUnderLock)
    }

    @Test
    fun `a sign-out before the demo sign-in looks at the stored student keeps it from owing a clearing`() = runTest {
        stored = OTHER_STUDENT to OLD_PASSWORD
        onDemoCheck = { signOut() }

        assertEquals(TypedAccountSignIn.Outcome.NOT_SIGNED_IN, signIn(password = DEMO_PASSWORD))

        assertEquals(emptyList<String>(), steps)
        assertEquals(null, stored)
    }

    @Test
    fun `a wrong password leaves the stored student signed in`() = runTest {
        stored = OTHER_STUDENT to OLD_PASSWORD
        signedIn = true
        accepts = false

        val outcome = runCatching { typedSignIn().signIn(STUDENT, NEW_PASSWORD, prepareSignedIn = {}) { _, _ -> SignInAttempt.SIGNED_IN } }

        assertTrue(outcome.isFailure || outcome.getOrNull() == TypedAccountSignIn.Outcome.NOT_SIGNED_IN)
        assertEquals(OTHER_STUDENT to OLD_PASSWORD, stored)
        assertEquals("no sign-out ran", 0, signOuts)
        assertTrue(signedIn)
        assertEquals(emptyList<String>(), steps)
    }

    @Test
    fun `the sign-in waits for the sign-out's wipe before it stores`() = runTest {
        stored = OTHER_STUDENT to OLD_PASSWORD
        // The wipe runs on the application scope, and takes its time.
        val left = CompletableDeferred<Unit>()
        onLeave = { left.complete(Unit) }
        val signingIn = launch { signIn() }
        left.await()
        testScheduler.advanceUntilIdle()

        assertEquals("nothing stored during the wipe, the wipe would take it", listOf("leave"), steps)
        assertEquals(null, stored)

        session.open()
        signingIn.join()

        assertEquals(STUDENT to NEW_PASSWORD, stored)
        assertEquals(listOf("leave", "owed", "store", "prepare", "shown", "rest"), steps)
    }

    @Test
    fun `a sign-in cancelled during the wipe leaves nobody stored, and the next one free`() = runTest {
        stored = OTHER_STUDENT to OLD_PASSWORD
        val left = CompletableDeferred<Unit>()
        onLeave = { left.complete(Unit) }
        val signingIn = launch { signIn() }
        left.await()
        testScheduler.advanceUntilIdle()

        signingIn.cancelAndJoin()
        session.open()

        assertEquals(null, stored)
        assertEquals(TypedAccountSignIn.Outcome.SIGNED_IN, signIn())
        assertEquals(STUDENT to NEW_PASSWORD, stored)
    }

    @Test
    fun `a sign-out landing during the wipe of the one this sign-in started is waited out too`() = runTest {
        stored = OTHER_STUDENT to OLD_PASSWORD
        val left = CompletableDeferred<Unit>()
        onLeave = {
            // A second sign-out, the session closed again as the first opens it.
            session.open()
            synchronized(accountLock) { session.signIns.end() }
            signOut()
            left.complete(Unit)
        }
        val signingIn = launch { signIn() }
        left.await()
        testScheduler.advanceUntilIdle()
        assertEquals(null, stored)

        session.open()
        signingIn.join()

        assertEquals(STUDENT to NEW_PASSWORD, stored)
    }

    @Test
    fun `a sign-out that overtook the school's answer signs nobody else out, and stores nothing`() = runTest {
        stored = OTHER_STUDENT to OLD_PASSWORD
        onPost = { signOut() }

        assertEquals(TypedAccountSignIn.Outcome.NOT_SIGNED_IN, signIn())

        assertEquals("the sign-in leaves nothing itself", emptyList<String>(), steps)
        assertEquals(null, stored)
    }

    @Test
    fun `the same student's sign-in, and one with nobody stored, sign nobody out`() = runTest {
        assertEquals(TypedAccountSignIn.Outcome.SIGNED_IN, signIn())
        stored = null

        assertEquals(TypedAccountSignIn.Outcome.SIGNED_IN, signIn())

        assertFalse("leave" in steps)
        assertEquals(0, signOuts)
    }

    @Test
    fun `the demo account over a stored student signs that student out first`() = runTest {
        stored = OTHER_STUDENT to OLD_PASSWORD

        assertEquals(TypedAccountSignIn.Outcome.DEMO, signIn(password = DEMO_PASSWORD))

        assertEquals(STUDENT to DEMO_PASSWORD, stored)
        assertEquals(1, signOuts)
        assertEquals(listOf("leave", "owed", "demo", "store", "prepare", "shown"), steps)
    }

    @Test
    fun `the demo account signs in on the device, and its store lifts the refusal too`() = runTest {
        val outcome = signIn(password = DEMO_PASSWORD)

        assertEquals(TypedAccountSignIn.Outcome.DEMO, outcome)
        assertEquals(emptyList<String>(), requests)
        assertEquals(STUDENT to DEMO_PASSWORD, stored)
        assertFalse(latch.isRejected)
        // Owed before demo mode, which is on disk too, goes on.
        assertEquals(listOf("owed", "demo", "store", "prepare", "shown"), steps)
    }

    @Test
    fun `a sign-out as the school answers keeps the sign-in from storing anything`() = runTest {
        // logout() takes no sign-in lock, so it can land between the school's answer and the store.
        onPost = { signOut() }

        val outcome = signIn()

        assertEquals(TypedAccountSignIn.Outcome.NOT_SIGNED_IN, outcome)
        assertEquals(null, stored)
        assertEquals(emptyList<String>(), steps)
        assertFalse(signedIn)
    }

    @Test
    fun `a sign-out before the account shows keeps it from showing as signed in`() = runTest {
        prepare = { signOut() }

        val outcome = signIn()

        assertEquals(TypedAccountSignIn.Outcome.NOT_SIGNED_IN, outcome)
        assertEquals(null, stored)
        assertEquals(listOf("owed", "store", "prepare"), steps)
        assertFalse(signedIn)
    }

    @Test
    fun `a sign-out while the demo account signs in stores nothing`() = runTest {
        onDemo = { signOut() }

        val outcome = signIn(password = DEMO_PASSWORD)

        assertEquals(TypedAccountSignIn.Outcome.NOT_SIGNED_IN, outcome)
        assertEquals(null, stored)
        assertFalse(signedIn)
    }

    @Test
    fun `what comes before the showing runs under the sign-in that shows`() = runTest {
        signIn()

        assertSame(session.signIns.current, preparedUnder)
    }

    @Test
    fun `the demo signs in under a sign-in of its own, which is the one that shows`() = runTest {
        val from = session.signIns.current

        assertEquals(TypedAccountSignIn.Outcome.DEMO, signIn(password = DEMO_PASSWORD))

        assertFalse(from.isCurrent)
        assertTrue(preparedUnder!!.isDemo)
        assertSame(session.signIns.current, preparedUnder)
        assertTrue(signedIn)
    }

    @Test
    fun `a sign-out while the demo's data is written stores nothing, though the next sign-in has opened`() = runTest {
        // The wipe over: the sign-in to ask about is the demo's own, not the one open by now.
        onDemoWrite = {
            signOut()
            session.open()
        }

        assertEquals(TypedAccountSignIn.Outcome.NOT_SIGNED_IN, signIn(password = DEMO_PASSWORD))

        assertEquals(null, stored)
        assertFalse(signedIn)
    }

    @Test
    fun `a sign-out that ended the sign-in before the demo went on stores nothing and shows nothing`() = runTest {
        onDemo = { signOut() }

        val outcome = signIn(password = DEMO_PASSWORD)

        assertEquals(TypedAccountSignIn.Outcome.NOT_SIGNED_IN, outcome)
        assertEquals(listOf("owed", "demo"), steps)
    }

    @Test
    fun `the backend session is told before the registration, so a sign-in cut off during it still tells it`() = runTest {
        val steps = mutableListOf<String>()
        val following = launch {
            followTypedSignIn(
                startSettingsCopy = { steps += "settings copy" },
                gained = { steps += "backend session" },
                register = { steps += "registration"; awaitCancellation() },
            )
        }
        testScheduler.runCurrent()

        following.cancelAndJoin()

        assertEquals(listOf("settings copy", "backend session", "registration"), steps)
    }

    private fun answer(request: Request): Response {
        requests += request.method
        val (url, html) = if (request.method == "POST") {
            onPost()
            if (accepts) SERVICE to SERVICE_PAGE else LOGIN_URL to LOGIN_PAGE_REFUSED
        } else {
            // Every visit to the service lands on the school's sign-in form.
            LOGIN_URL to LOGIN_PAGE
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
        const val OTHER_STUDENT = "B00000001"
        const val OLD_PASSWORD = "old-password"
        const val NEW_PASSWORD = "new-password"
        const val DEMO_PASSWORD = "made-up-demo-password"
        const val SERVICE = "https://courseselection.ntust.edu.tw/"
        const val LOGIN_URL = "https://ssoam2.ntust.edu.tw/account/login?ReturnUrl=%2Fconnect"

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
            """<div class="validation-summary-errors"><ul><li>Wrong account or password</li></ul></div><form""",
        )

        const val SERVICE_PAGE = "<html><body>Course selection</body></html>"
    }
}
