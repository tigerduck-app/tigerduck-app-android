package org.ntust.app.tigerduck.auth

import android.app.Application
import android.content.Context
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.network.FakeSchool
import org.ntust.app.tigerduck.network.MoodleWebserviceError
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * How many times each way of signing in posts the school password, over the app's real sign-in, its
 * real jar and a fake school that keeps sessions ([FakeSchool]). Each post the school refuses
 * counts toward the account's lockout, so none of these numbers may grow.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PasswordPostsTest {

    private val context = RuntimeEnvironment.getApplication()
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val idleScope = CoroutineScope(Job().apply { cancel() })
    private val school = FakeSchool(PASSWORD)

    /** The backend's logins, by the Moodle token each brought. */
    private val backendLogins = CopyOnWriteArrayList<String>()
    private var onBackendLogin: () -> Unit = {}

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
    }

    @After
    fun tearDown() = runBlocking { withTimeout(10_000) { appScope.coroutineContext.job.apply { cancel() }.join() } }

    private val backend = OkHttpClient.Builder().addInterceptor { chain ->
        val sent = okio.Buffer().also { chain.request().body!!.writeTo(it) }.readUtf8()
        backendLogins += org.json.JSONObject(sent).getString("moodle_token")
        onBackendLogin()
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body("""{"access_token":"a","refresh_token":"r","expires_in":3600,"device_id":"d"}""".toResponseBody("application/json".toMediaType()))
            .build()
    }.build()

    private fun world(stored: Boolean = false, moodleToken: String? = null): AccountWorld {
        val prefs = context.getSharedPreferences("tigerduck_credentials", Context.MODE_PRIVATE)
        prefs.edit().clear().apply {
            if (stored) putString("ntust_student_id", STUDENT).putString("ntust_password", PASSWORD)
            if (moodleToken != null) putString("moodle_token", moodleToken)
        }.commit()
        return accountWorld(context, prefs, appScope, idleScope, backendLogin = backend, network = school::client)
            .also { it.appPrefs.announcementApiBaseUrlOverride = "http://127.0.0.1:9/v3" }
    }

    /** What the class table does to read its list: course selection's page, signing in there when it is bounced. */
    private suspend fun AccountWorld.openCourseSelection() {
        assertTrue(auth.ensureAuthenticated { throw AssertionError(it) })
        assertTrue(sso.ensureServiceLogin("https://${FakeSchool.SELECTION}/", STUDENT, PASSWORD))
    }

    /** What any page that finds no backend session or no Moodle token does. */
    private suspend fun AccountWorld.settled() {
        tokens.signInIfSignedOut()
        moodle.renewToken(null)
    }

    @Test
    fun `a first sign-in with Home, the class table and the sync all starting at once posts it once`() = runBlocking<Unit> {
        val w = world()

        assertTrue(w.auth.login(STUDENT, PASSWORD))
        listOf(
            async(Dispatchers.IO) { w.moodle.renewToken(null) },
            async(Dispatchers.IO) { w.openCourseSelection() },
            async(Dispatchers.IO) { w.tokens.signInIfSignedOut() },
        ).awaitAll()

        assertEquals(listOf(STUDENT), school.passwordPosts)
        assertEquals("one backend login", 1, backendLogins.size)
        assertTrue(w.tokens.isLoggedIn)
    }

    @Test
    fun `pages that start the moment the account shows, before the Moodle token is there, post none`() = runBlocking<Unit> {
        val w = world()
        val shown = CountDownLatch(1)
        val pages = async(Dispatchers.IO) {
            shown.await(10, TimeUnit.SECONDS)
            listOf(async { w.moodle.renewToken(null) }, async { w.openCourseSelection() }, async { w.tokens.signInIfSignedOut() }).awaitAll()
        }

        assertTrue(w.auth.login(STUDENT, PASSWORD) { shown.countDown() })
        pages.await()

        assertEquals(listOf(STUDENT), school.passwordPosts)
        assertEquals("one backend login", 1, backendLogins.size)
    }

    @Test
    fun `signing in again as the same student posts it once more, and Moodle none`() = runBlocking<Unit> {
        val w = world(stored = true, moodleToken = "dead")

        assertTrue(w.auth.login(STUDENT, PASSWORD))
        w.settled()

        assertEquals(1, school.passwordPosts.size)
        assertEquals("the fresh token, not the dead one", listOf("token-1"), backendLogins)
    }

    @Test
    fun `a wrong password typed is posted once, and nothing follows it`() = runBlocking<Unit> {
        val w = world()

        assertFalse(w.auth.login(STUDENT, "mistyped"))
        // What follows a sign-in finds no password kept to post.
        assertTrue(runCatching { w.settled() }.exceptionOrNull() is MoodleWebserviceError.MissingStoredCredentials)

        assertEquals(1, school.passwordPosts.size)
        assertTrue(school.requests.none { FakeSchool.MOODLE in it })
        assertTrue(backendLogins.isEmpty())
    }

    @Test
    fun `a start with a live Moodle token posts it once, for the school's session`() = runBlocking<Unit> {
        val w = world(stored = true, moodleToken = "live")

        w.openCourseSelection()
        w.tokens.signInIfSignedOut()

        assertEquals(1, school.passwordPosts.size)
        assertEquals(listOf("live"), backendLogins)
    }

    @Test
    fun `a start with no Moodle token posts it once, Moodle's sign-in going on the school's session`() = runBlocking<Unit> {
        val w = world(stored = true)

        w.openCourseSelection()
        w.settled()

        assertEquals(1, school.passwordPosts.size)
    }

    /** Each finds no session and opens the form before the other's post is answered; one post each at most, as ever. */
    @Test
    fun `a start with a dead Moodle token and no session posts it twice at the very most`() = runBlocking<Unit> {
        val w = world(stored = true, moodleToken = "dead")
        school.onPost = {
            val until = System.currentTimeMillis() + 2_000
            while (school.requests.none { "launch.php" in it } && System.currentTimeMillis() < until) Thread.sleep(5)
        }

        listOf(async(Dispatchers.IO) { w.openCourseSelection() }, async(Dispatchers.IO) { w.moodle.renewToken("dead") }).awaitAll()

        assertTrue("${school.passwordPosts.size} posts", school.passwordPosts.size in 1..2)
    }

    @Test
    fun `renewing a session SSO still holds posts none, wherever it is asked for`() = runBlocking<Unit> {
        val w = world(stored = true, moodleToken = "live")
        w.openCourseSelection()
        school.passwordPosts.clear()

        // The app's own hour is over; SSO's session is not.
        w.appPrefs.clearSsoTimestamp()
        w.openCourseSelection()
        w.moodle.renewToken("live")

        assertEquals(emptyList<String>(), school.passwordPosts)
    }

    private companion object {
        const val STUDENT = "B00015999"
        const val PASSWORD = "made-up-password"
    }
}
