package org.ntust.app.tigerduck.push

import android.app.Application
import android.content.Context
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
import org.junit.Assert.assertTrue
import org.junit.Before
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

    private lateinit var context: Application
    private lateinit var prefs: AppPreferences
    private lateinit var tokens: V3TokenStore
    private lateinit var auth: AuthTokenManager

    private val registers = CopyOnWriteArrayList<Pair<String, String?>>()

    // When set, the next registration waits for it to complete with a status.
    @Volatile
    private var held: CompletableFuture<Int>? = null

    private val client = OkHttpClient.Builder().addInterceptor { chain -> answer(chain.request()) }.build()

    @Before
    fun setUp() {
        ApiVersionGate.resetForTesting()
        context = RuntimeEnvironment.getApplication()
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
                owed = OwedUnregister(NoOwedUnregister),
                deleteDevice = PushApiClient(client, prefs, auth)::deleteDevice,
                refresh = auth::refreshDeparting,
                sessionAt = { _ -> auth.isLoggedIn },
                now = System::currentTimeMillis,
                endpoint = { resolveAnnouncementEndpoint(prefs).url },
            ),
        )
    }

    /** Whether the report still holds an `app_version_retired` back; asked once nothing is on the wire. */
    private fun holds(): Boolean = ApiVersionGate.holdsVersionRetirement?.invoke() == true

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
        held = CompletableFuture.completedFuture(503)
        service().startVersionReport()
        awaitUntil { !holds() }
        held = null

        service().startVersionReport()
        awaitUntil { !holds() }

        assertEquals(2, registers.size)
    }

    private object NoOwedUnregister : PendingUnregisterStore {
        override fun load() = emptyList<PendingUnregister>()
        override fun save(pending: PendingUnregister) = true
        override fun clear(base: String?) = Unit
    }
}
