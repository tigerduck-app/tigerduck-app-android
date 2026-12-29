package org.ntust.app.tigerduck.auth

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.Looper
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.auth.session.Account
import org.ntust.app.tigerduck.auth.session.AccountEvent
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * [AuthService.login] ends the moment the account shows as signed in, before the Moodle token
 * and the backend login that follow; and it may run off the main thread, as that page runs it. Over the real services:
 * the school is a fake, and the Moodle token's harvest is refused.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SignInToldOnShowTest {

    private val context = RuntimeEnvironment.getApplication()

    /** Where the page runs the sign-in: off the main thread, as the application's scope does. */
    private val signInScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val idleScope = CoroutineScope(Job().apply { cancel() })

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
    }

    @After
    fun tearDown() {
        signInScope.cancel()
    }

    private fun storedStudent(moodleToken: String? = null): SharedPreferences {
        val credentialPrefs = context.getSharedPreferences("tigerduck_credentials", Context.MODE_PRIVATE)
        credentialPrefs.edit().clear()
            .putString("ntust_student_id", FIRST)
            .putString("ntust_password", "first-password")
            .apply { if (moodleToken != null) putString("moodle_token", moodleToken) }
            .commit()
        return credentialPrefs
    }

    /** Runs what the sign-in hands the main thread until it ends, as the app's main thread would. */
    private fun <T> Deferred<T>.awaitWithMainThread(): T {
        val until = System.currentTimeMillis() + 10_000
        while (!isCompleted && System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        assertTrue("the sign-in ended in time", isCompleted)
        return runBlocking { await() }
    }

    @Test
    fun `the sign-in ends once the account shows, told once, while the backend login goes on by itself`() {
        val logins = AtomicInteger()
        val loginOut = CountDownLatch(1)
        val loginBack = CountDownLatch(1)
        val backend = OkHttpClient.Builder().addInterceptor { chain ->
            logins.incrementAndGet()
            loginOut.countDown()
            loginBack.await(10, TimeUnit.SECONDS)
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(
                    """{"access_token":"a","refresh_token":"r","expires_in":3600,"device_id":"d"}"""
                        .toResponseBody("application/json".toMediaType()),
                )
                .build()
        }.build()
        // This student's token from before, which the refused harvest falls back to.
        val w = accountWorld(context, storedStudent(moodleToken = "made-up-token"), signInScope, idleScope, backendLogin = backend)
        w.appPrefs.announcementApiBaseUrlOverride = "http://127.0.0.1:9/v3"
        val told = CopyOnWriteArrayList<String>()

        val signIn = signInScope.async {
            w.auth.login(FIRST, "first-password-again") { told += "shown ${w.auth.authState.value}, backend ${w.tokens.isLoggedIn}" }
        }
        assertTrue("the backend login went out", loginOut.await(10, TimeUnit.SECONDS))

        assertEquals("told before the backend login is back", listOf("shown true, backend false"), told)
        assertTrue("the sign-in is over", signIn.awaitWithMainThread())
        assertFalse(w.auth.isLoggingIn.value)
        assertFalse(w.tokens.isLoggedIn)
        // What needs the school's session goes on meanwhile, and what needs the backend's joins the login.
        assertTrue(signInScope.async { w.auth.ensureAuthenticated() }.awaitWithMainThread())
        val joined = signInScope.async { w.tokens.signInIfSignedOut() }
        Thread.sleep(100)
        assertFalse(joined.isCompleted)

        loginBack.countDown()
        assertTrue(joined.awaitWithMainThread())
        assertEquals("told once", 1, told.size)
        assertEquals("one login", 1, logins.get())
    }

    @Test
    fun `a sign-in the school does not take never says it signed in, and shows its error`() {
        val w = accountWorld(
            context, context.getSharedPreferences("tigerduck_credentials", Context.MODE_PRIVATE).also { it.edit().clear().commit() },
            signInScope, idleScope,
        ) { throw IOException("no school in this test") }
        val told = CopyOnWriteArrayList<Unit>()

        val signIn = signInScope.async { w.auth.login(FIRST, "first-password") { told += Unit } }

        assertFalse(signIn.awaitWithMainThread())
        assertEquals(0, told.size)
        assertNotNull(w.auth.loginError.value)
        assertFalse(w.auth.authState.value)
        assertFalse(w.auth.isLoggingIn.value)
    }

    @Test
    fun `a sign-in off the main thread over another student signs that one out on the main thread`() {
        val w = accountWorld(context, storedStudent(), signInScope, idleScope)
        // Every sign-out runs on the main thread: NotificationSettingsSync's records rely on it.
        val signedOutOnMain = CopyOnWriteArrayList<Boolean>()
        val following = CoroutineScope(Dispatchers.Unconfined).launch(start = CoroutineStart.UNDISPATCHED) {
            w.sessions.events.collect {
                if (it is AccountEvent.SignedOut && it.account == Account.SCHOOL) {
                    signedOutOnMain += Looper.myLooper() == Looper.getMainLooper()
                }
            }
        }

        val signIn = signInScope.async { w.auth.login(SECOND, "second-password") }

        assertTrue(signIn.awaitWithMainThread())
        following.cancel()
        assertEquals(listOf(true), signedOutOnMain)
        assertEquals(SECOND, w.credentials.ntustStudentId)
    }

    private companion object {
        const val FIRST = "B00000001"
        const val SECOND = "B00000002"
    }
}
