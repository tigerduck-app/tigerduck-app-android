package org.ntust.app.tigerduck.ui.screen.classtable.penpal

import android.app.Application
import android.content.Context
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.appicon.AppIcon
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.auth.AuthTokenManager
import org.ntust.app.tigerduck.auth.session.Account
import org.ntust.app.tigerduck.auth.session.AccountEvent
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.SignOutReason
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.CredentialManager
import org.ntust.app.tigerduck.data.preferences.V3TokenStore
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.network.resolveAnnouncementEndpoint
import org.ntust.app.tigerduck.penpal.PenPalBackend
import org.ntust.app.tigerduck.penpal.PenPalClient
import org.ntust.app.tigerduck.penpal.PenPalCodeModel
import org.ntust.app.tigerduck.penpal.PenPalRequestModel
import org.ntust.app.tigerduck.penpal.PenPalRequestModel.Step
import org.ntust.app.tigerduck.penpal.PenPalRequests
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.ui.screen.announcements.testSessions
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableImportViewModel
import org.ntust.app.tigerduck.util.bare
import org.ntust.app.tigerduck.util.set
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * The school's sign-out ends the pairing code on screen and the request under way, both held at
 * the activity, and no request of either reaches the backend after it: not the code's take-back or
 * the request's withdrawal, which the backend would answer for an account no longer signed in, nor
 * a poll of either. Against the real [PenPalClient], with every request answered by an interceptor
 * here, so nothing leaves the JVM.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PenPalSignOutTest {
    private val dispatcher = StandardTestDispatcher()
    private val context = RuntimeEnvironment.getApplication()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    /** Each request on the wire, as `METHOD path`. */
    private val sent = CopyOnWriteArrayList<String>()
    private val answers = ConcurrentLinkedQueue<Pair<Int, String>>()

    private val wire = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val request = chain.request()
            sent += "${request.method} ${request.url.encodedPath.removePrefix("/api/")}"
            val (code, body) = answers.poll() ?: (500 to "")
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }
        .build()

    /**
     * The real client, each call the models make recorded by name and counted while under way, so
     * a test waits for every call to settle rather than for a while.
     */
    private class Counting(private val inner: PenPalBackend) : PenPalBackend by inner {
        val made = CopyOnWriteArrayList<String>()
        val out = AtomicInteger()

        private suspend fun <T> call(name: String, request: suspend () -> T): T {
            made += name
            out.incrementAndGet()
            try {
                return request()
            } finally {
                out.decrementAndGet()
            }
        }

        override suspend fun issueCode(signIn: SignIn) = call("issue") { inner.issueCode(signIn) }
        override suspend fun owner(code: String, signIn: SignIn) = call("owner") { inner.owner(code, signIn) }
        override suspend fun code(id: String, signIn: SignIn) = call("code") { inner.code(id, signIn) }
        override suspend fun takeBack(id: String, signIn: SignIn) = call("take-back") { inner.takeBack(id, signIn) }
        override suspend fun look(code: String, signIn: SignIn) = call("look") { inner.look(code, signIn) }
        override suspend fun ask(code: String, signIn: SignIn) = call("ask") { inner.ask(code, signIn) }
        override suspend fun withdraw(code: String, signIn: SignIn) = call("withdraw") { inner.withdraw(code, signIn) }
    }

    private lateinit var sessions: AccountSessions
    private lateinit var backend: Counting
    private lateinit var codes: PenPalCodeViewModel
    private lateinit var imports: ClassTableImportViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        val prefs = AppPreferences(context).apply { announcementApiBaseUrlOverride = "http://127.0.0.1:9/api" }
        // Never the real backend, even past the interceptor.
        assertTrue(resolveAnnouncementEndpoint(prefs).overrideApplied)
        val tokens = V3TokenStore(context.getSharedPreferences("v3-tokens-pen-pal-sign-out-test", Context.MODE_PRIVATE))
        tokens.save("access", "refresh", Long.MAX_VALUE)
        backend = Counting(PenPalClient(wire, prefs, AuthTokenManager(tokens, wire, prefs, "device-1")) { false })

        sessions = testSessions(context)
        sessions.school.signedInFrom(MutableStateFlow(true))
        codes = PenPalCodeViewModel(
            buildPairs = { true },
            newModel = {
                PenPalCodeModel(
                    sessions.school.signIns.current, ACCOUNT, backend, { null }, demoAccount = false, refresh = {},
                    naming = { _, _, _ -> }, clock = Instant::now, scope = scope,
                )
            },
            schoolChanges = sessions.school.changes,
            launcherIcon = flowOf(AppIcon.DEFAULT),
            scope = scope,
        )
        val credentials = CredentialManager(context.getSharedPreferences("credentials-pen-pal-sign-out-test", 0))
        credentials.ntustStudentId = ACCOUNT
        val auth = bare<AuthService>().also {
            it.set("authState", MutableStateFlow(true))
            it.set("credentials", credentials)
        }
        val requests = PenPalRequests(
            { PenPalRequestModel(backend, blocked = { null }, refresh = {}, naming = { _, _, _ -> }, scope = scope) },
            scope,
        )
        imports = ClassTableImportViewModel(
            context,
            ImportedClassTableStore({ ImportedClassTableStore.fileIn(context) }, { ACCOUNT }, Dispatchers.Unconfined),
            auth,
            bare(),
            sessions,
            requests,
        )
        dispatcher.scheduler.runCurrent()
    }

    @After
    fun tearDown() {
        codes.viewModelScope.cancel()
        imports.viewModelScope.cancel()
        scope.cancel()
        Dispatchers.resetMain()
    }

    private fun signOut() {
        sessions.school.signIns.end()
        sessions.emit(AccountEvent.SignedOut(Account.SCHOOL, SignOutReason.SCHOOL, sessions.school.signIns.current, null))
        dispatcher.scheduler.runCurrent()
    }

    /** Waits for [condition], which a request on the I/O dispatcher meets. */
    private fun eventually(condition: () -> Boolean) {
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
        while (!condition()) {
            check(System.nanoTime() < until) { "timed out" }
            dispatcher.scheduler.runCurrent()
            Thread.sleep(5)
        }
    }

    @Test
    fun `a sign-out ends the code on screen, and neither its take-back nor a poll reaches the backend`() = runBlocking {
        answers += 201 to """{"id": "$CODE_ID", "code": "$CODE", "link": "$LINK", "expires_at": "2026-12-09T01:55:00+00:00"}"""
        answers += 200 to """{"student": {"student_id": "$ACCOUNT", "name": "王小華"}}"""
        codes.open()
        val model = codes.model.value!!
        model.poll()
        assertEquals(CODE_ID, model.state.value.code?.id)
        assertEquals(listOf("POST pen-pals/codes", "POST pen-pals/codes/inviter"), sent)

        signOut()

        assertNull(codes.model.value)
        // Whatever the close sent for, once it has settled.
        eventually { backend.out.get() == 0 }
        val before = backend.made.size
        model.poll()
        assertEquals("the sign-out closed the model: a poll asks nothing", before, backend.made.size)
        assertEquals("nothing after the sign-out", 2, sent.size)
    }

    @Test
    fun `a sign-out ends the request waiting, and neither its withdrawal nor a poll reaches the backend`() = runBlocking {
        answers += 200 to """{"status": "waiting", "expires_at": "2026-12-09T01:55:00+00:00", "student": {"student_id": "B11300009", "name": "王小明"}}"""
        imports.openLink(LINK)
        eventually { imports.pairing.value?.step?.value is Step.Confirm }
        val request = imports.pairing.value!!
        answers += 200 to """{"status": "asked", "expires_at": "2026-12-09T01:55:00+00:00", "student": null, "pen_pal": null}"""
        imports.answerPairing(request, PenPalAnswer.Invite)
        eventually { request.step.value is Step.Waiting }
        assertEquals(listOf("POST pen-pals/codes/look", "POST pen-pals/codes/ask"), sent)

        signOut()

        assertNull(imports.pairing.value)
        assertTrue(request.isIdle)
        request.cancel()
        request.poll()
        // Whatever the end and these sent for, once it has settled.
        eventually { backend.out.get() == 0 }
        assertEquals("nothing after the sign-out", 2, sent.size)
    }

    private companion object {
        const val ACCOUNT = "B11300000"
        const val CODE_ID = "5d1c9a62-3b0e-4f4a-8a51-7c2d9e0f1a2b"
        const val CODE = "7K2M9XQ4T8RWN6C3HVPJ5YDA0B"
        const val LINK = "HTTPS://SHARE.TIGERDUCK.APP/PENPAL/$CODE"
    }
}
