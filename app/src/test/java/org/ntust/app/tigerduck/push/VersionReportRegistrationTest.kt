package org.ntust.app.tigerduck.push

import android.app.Application
import android.content.Context
import androidx.work.Configuration
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.BuildConfig
import org.ntust.app.tigerduck.auth.AuthTokenManager
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.CredentialManager
import org.ntust.app.tigerduck.data.preferences.UiLanguageMonitor
import org.ntust.app.tigerduck.data.preferences.V3TokenStore
import org.ntust.app.tigerduck.network.ApiVersionGate
import org.ntust.app.tigerduck.network.backend.BackendError
import org.ntust.app.tigerduck.network.resolveAnnouncementEndpoint
import org.ntust.app.tigerduck.shared.RequestStop
import org.ntust.app.tigerduck.util.RequestStopRule
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * [PushRegistrationService.startVersionReport] on either flavor: fdroid has no FCM token, so this
 * registration is the only one that tells the backend its version after an update.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class VersionReportRegistrationTest {
    @get:Rule val stop = RequestStopRule()

    private lateinit var context: Application
    private lateinit var prefs: AppPreferences
    private lateinit var tokens: V3TokenStore
    private lateinit var auth: AuthTokenManager

    private val registers = CopyOnWriteArrayList<Pair<String, String?>>()

    // Every request's method and path, in the order the backend answered them.
    private val answered = CopyOnWriteArrayList<String>()

    // When set, the next registration waits for it to complete with a status.
    @Volatile
    private var held: CompletableFuture<Int>? = null

    private val client = OkHttpClient.Builder().addInterceptor { chain -> answer(chain.request()) }.build()

    @Before
    fun setUp() {
        ApiVersionGate.resetForTesting()
        context = RuntimeEnvironment.getApplication()
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
        prefs = AppPreferences(context)
        prefs.hasCompletedOnboarding = true
        tokens = V3TokenStore(context.getSharedPreferences("v3-tokens-version-test", Context.MODE_PRIVATE))
    }

    @After
    fun tearDown() = ApiVersionGate.resetForTesting()

    private fun answer(request: Request): Response {
        val code = if (request.url.encodedPath.endsWith("/devices/register")) {
            registers += Buffer().also { request.body!!.writeTo(it) }.readUtf8() to request.header("Authorization")
            held?.get(10, TimeUnit.SECONDS) ?: 200
        } else {
            200
        }
        answered += request.method + " " + request.url.encodedPath
        val body = if (code in 200..299) """{"device_id":"device-1","push_token_id":null}""" else """{"detail":"refused"}"""
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()
    }

    private fun TestScope.service(signedIn: Boolean = true): PushRegistrationService {
        if (signedIn) tokens.save("access-1", "refresh-1", expiresAt = Long.MAX_VALUE)
        auth = AuthTokenManager(tokens, client, prefs, deviceUuid = "device-1")
        val credentials = CredentialManager(context.getSharedPreferences("credentials-version-test", Context.MODE_PRIVATE))
        return PushRegistrationService(
            context = context,
            identity = PushIdentity(prefs, context, credentials),
            api = PushApiClient(client, prefs, auth),
            authTokenManager = auth,
            appPreferences = prefs,
            uiLanguage = UiLanguageMonitor(prefs),
            scope = backgroundScope,
            departingUnregister = DepartingDeviceUnregister(
                owed = OwedUnregister(owedStore),
                deleteDevice = PushApiClient(client, prefs, auth)::deleteDevice,
                refresh = auth::refreshDeparting,
                sessionAt = { _ -> auth.isLoggedIn },
                now = System::currentTimeMillis,
                endpoint = { resolveAnnouncementEndpoint(prefs).url },
            ),
            permissionReport = NotificationPermissionReport(
                { permission }, { "device-1" }, PushApiClient(client, prefs, auth), { auth.isLoggedIn }, { prefs.hasCompletedOnboarding },
            ).also { permissionReport = it },
        )
    }

    /** The notification permission as the system reports it to the last [service]; none asked for by default. */
    private var permission: String? = null
    private lateinit var permissionReport: NotificationPermissionReport

    /** Whether the report still holds an `app_version_retired` back; asked once nothing is on the wire. */
    private fun holds(): Boolean = ApiVersionGate.holdsVersionRetirement?.invoke(System.nanoTime()) == true

    private suspend fun awaitUntil(condition: () -> Boolean) = withContext(Dispatchers.Default) {
        withTimeout(5_000) { while (!condition()) delay(10) }
    }

    @Test
    fun `the first start of a build tells the backend its version, as the account, with no token`() = runTest {
        service().startVersionReport()
        awaitUntil { !holds() }

        val (body, authorization) = registers.single()
        val json = JSONObject(body)
        assertEquals("Bearer access-1", authorization)
        assertEquals(BuildConfig.VERSION_NAME, json.getString("app_version"))
        assertEquals(BuildConfig.VERSION_CODE.toString(), json.getString("app_build"))
        for (key in listOf("push_token", "device_secret", "cloud_sync_enabled", "server_push_enabled")) {
            assertFalse("$key is not the report's to send", json.has(key))
        }
    }

    /**
     * The report carries the notification permission on either flavor (#851): F-Droid has no push,
     * but the portal reads the field for every device. Once it lands, a return reports nothing more.
     */
    @OptIn(org.ntust.app.tigerduck.auth.session.StartsAccountWork::class)
    @Test
    fun `the report carries the notification permission, which counts as sent once it lands`() = runTest {
        permission = "denied"
        service().startVersionReport()
        awaitUntil { !holds() }

        permissionReport.sendIfChanged(auth.session.current)

        assertEquals("denied", JSONObject(registers.single().first).getString("notification_permission"))
        assertTrue("a return reports nothing the report sent", answered.none { it.startsWith("PATCH ") })
    }

    @Test
    fun `the next start of the same build sends nothing`() = runTest {
        service().startVersionReport()
        awaitUntil { !holds() }

        service().startVersionReport()

        assertFalse(holds())
        assertEquals(1, registers.size)
    }

    @Test
    fun `a signed-out start sends nothing, and a retirement is about this build`() = runTest {
        service(signedIn = false).startVersionReport()
        awaitUntil { !holds() }

        ApiVersionGate.note(BackendError(410, "app_version_retired"))

        assertTrue(registers.isEmpty())
        assertTrue(ApiVersionGate.isRetired.value)
    }

    @Test
    fun `the demo sends nothing`() = runTest {
        val service = service(signedIn = false)
        auth.session.signIns.startDemo()

        service.startVersionReport()
        awaitUntil { !holds() }

        assertTrue(registers.isEmpty())
    }

    @Test
    fun `a retirement while the report is out waits for it, and one after it latches`() = runTest {
        val answer = CompletableFuture<Int>().also { held = it }
        service().startVersionReport()
        awaitUntil { registers.isNotEmpty() }

        ApiVersionGate.note(BackendError(410, "app_version_retired"))
        assertFalse("the backend may still hold the build that ran before", ApiVersionGate.isRetired.value)

        answer.complete(200)
        awaitUntil { !holds() }
        ApiVersionGate.note(BackendError(410, "app_version_retired"))

        assertTrue("the backend judged this build", ApiVersionGate.isRetired.value)
        assertEquals(1, registers.size)
    }

    @Test
    fun `a report the backend refused is tried again at the next start`() = runTest {
        held = CompletableFuture.completedFuture(422)
        service().startVersionReport()
        awaitUntil { !holds() }
        held = null

        service().startVersionReport()
        awaitUntil { !holds() }

        assertEquals(2, registers.size)
    }

    /** The unregister a sign-out owes, kept in memory. */
    private val owedStore = object : PendingUnregisterStore {
        private var entries = emptyList<PendingUnregister>()
        override fun load() = entries.toList()
        override fun save(pending: PendingUnregister): Boolean {
            entries = listOf(pending)
            return true
        }
        override fun clear(base: String?) {
            entries = emptyList()
        }
    }

    @Test
    fun `a sign-out deletes the device only once the report on the wire is answered`() = runTest {
        val answer = CompletableFuture<Int>().also { held = it }
        val service = service()
        service.startVersionReport()
        awaitUntil { registers.isNotEmpty() }

        // The sign-out ends the session, and owes the DELETE under the one it ended.
        service.unregister(auth.logout())
        withContext(Dispatchers.Default) { delay(300) }
        val whileOut = answered.none { it.startsWith("DELETE ") }
        val keptWhileOut = owedStore.load().isNotEmpty()
        answer.complete(200)
        awaitUntil { answered.any { it.startsWith("DELETE ") } }

        assertTrue("a DELETE before the report's upsert lands would see the row brought back", whileOut)
        assertTrue("the debt is on disk while it waits, so a process ended meanwhile still owes it", keptWhileOut)
        assertTrue(answered.indexOfFirst { it.endsWith("/devices/register") } < answered.indexOfFirst { it.startsWith("DELETE ") })
    }

    @Test
    fun `a report a busy backend did not take is sent again at the next retirement`() = runTest {
        held = CompletableFuture.completedFuture(503)
        service().startVersionReport()
        awaitUntil { answered.any { it.endsWith("/devices/register") } }
        // The answer reaches the report's coroutine a moment after the backend gives it.
        withContext(Dispatchers.Default) { delay(200) }
        held = null

        ApiVersionGate.note(BackendError(410, "app_version_retired"))
        awaitUntil { !holds() }

        assertFalse("a 503 says nothing about the version the backend holds", ApiVersionGate.isRetired.value)
        assertEquals(2, registers.size)
    }

    /**
     * A student updates the app from the update page: the new build starts free, and its version goes
     * out though nothing could before. One that is still below the minimum sends it once it is freed.
     */
    @Test
    fun `an app that was blocked tells the backend its version once it may, and is not blocked by the build before`() = runTest {
        RequestStop.set(true)
        val service = service()
        service.startVersionReport()
        awaitUntil { runCatching { service.startVersionReport() }.isSuccess }
        assertTrue(registers.isEmpty())
        assertTrue("the backend still holds the build before", holds())

        RequestStop.set(false)
        ApiVersionGate.note(BackendError(410, "app_version_retired"), official = true)
        assertNull("judged by the build before", ApiVersionGate.retirement.value)
        // Each refusal held back asks for the report again, once the one called off has ended.
        awaitUntil { !holds() && registers.isNotEmpty() }

        assertEquals(BuildConfig.VERSION_NAME, JSONObject(registers.last().first).getString("app_version"))
        ApiVersionGate.note(BackendError(410, "app_version_retired"), official = true)
        assertEquals("now it is about this build", ApiVersionGate.Retirement.VERSION, ApiVersionGate.retirement.value)
    }

    /** Firebase can hand a new token over at any time; the registration waits, however often the block falls. */
    @Test
    fun `a push token that comes while requests are stopped registers once they go on`() = runTest {
        val service = service()
        for ((round, token) in listOf("token-1", "token-2").withIndex()) {
            RequestStop.set(true)
            service.update(token)
            testScheduler.advanceTimeBy(60_000)
            assertEquals("nothing went out", round, registers.size)

            RequestStop.set(false)
            awaitUntil { testScheduler.advanceTimeBy(300); registers.size > round }
            service.awaitRegistrations()
            assertTrue(registers.last().first, token in registers.last().first)
        }
    }
}
