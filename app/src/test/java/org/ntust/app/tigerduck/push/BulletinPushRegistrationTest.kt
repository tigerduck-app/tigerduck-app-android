package org.ntust.app.tigerduck.push

import android.app.Application
import android.content.Context
import androidx.work.Configuration
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assume.assumeFalse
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
import org.ntust.app.tigerduck.network.resolveAnnouncementEndpoint
import org.ntust.app.tigerduck.util.testSignIn
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Every registration with a token carries the device's bulletin push switch, as iOS's
 * `PushDeviceRequests.registerRequest` sends `bulletin_push_enabled`, so a backend row made anew,
 * at a sign-in or after a reinstall of its row, starts with what this phone shows.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class BulletinPushRegistrationTest {

    private lateinit var context: Application
    private lateinit var prefs: AppPreferences
    private lateinit var tokens: V3TokenStore
    private lateinit var auth: AuthTokenManager

    private val registers = CopyOnWriteArrayList<JSONObject>()

    private val client = OkHttpClient.Builder().addInterceptor { chain -> answer(chain.request()) }.build()

    @Before
    fun setUp() {
        ApiVersionGate.resetForTesting()
        context = RuntimeEnvironment.getApplication()
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
        prefs = AppPreferences(context).apply {
            hasCompletedOnboarding = true
            announcementApiBaseUrlOverride = "http://127.0.0.1:9/v4"
        }
        tokens = V3TokenStore(context.getSharedPreferences("v3-tokens-bulletin-push-test", Context.MODE_PRIVATE))
        tokens.save("access-1", "refresh-1", expiresAt = Long.MAX_VALUE)
        auth = AuthTokenManager(tokens, client, prefs, deviceUuid = "device-1")
    }

    private fun answer(request: Request): Response {
        val path = request.url.encodedPath
        val body = when {
            path.endsWith("/devices/register") -> {
                registers += JSONObject(Buffer().also { request.body!!.writeTo(it) }.readUtf8())
                """{"device_id":"device-1","push_token_id":1}"""
            }
            path.endsWith("/preferences") -> """{"bulletin_push_enabled":false}"""
            else -> "{}"
        }
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()
    }

    private fun TestScope.service(): PushRegistrationService {
        // Never the real backend, even past the answering one.
        check(resolveAnnouncementEndpoint(prefs).overrideApplied)
        val credentials = CredentialManager(context.getSharedPreferences("credentials-bulletin-push-test", Context.MODE_PRIVATE))
        return PushRegistrationService(
            context = context,
            identity = PushIdentity(prefs, context, credentials),
            api = PushApiClient(client, prefs, auth),
            authTokenManager = auth,
            appPreferences = prefs,
            uiLanguage = UiLanguageMonitor(prefs),
            scope = backgroundScope,
            departingUnregister = DepartingDeviceUnregister(
                owed = OwedUnregister(object : PendingUnregisterStore {
                    override fun load() = emptyList<PendingUnregister>()
                    override fun save(pending: PendingUnregister) = true
                    override fun clear(base: String?) = Unit
                }),
                deleteDevice = PushApiClient(client, prefs, auth)::deleteDevice,
                refresh = auth::refreshDeparting,
                sessionAt = { _ -> auth.isLoggedIn },
                now = System::currentTimeMillis,
                endpoint = { resolveAnnouncementEndpoint(prefs).url },
            ),
        )
    }

    private suspend fun PushRegistrationService.registerWith(token: String) {
        update(token)
        awaitRegistrations()
    }

    @Test
    fun `a registration says bulletin push is on until it is turned off`() = runTest {
        service().registerWith("fcm-1")

        assertEquals(true, registers.single().getBoolean("bulletin_push_enabled"))
    }

    @Test
    fun `a registration after the switch went off carries it off`() = runTest {
        // F-Droid has no push, and its client refuses the switch's change.
        assumeFalse(BuildConfig.FLAVOR.equals("fdroid", ignoreCase = true))
        BulletinPushSwitch(context, { "device-1" }, PushApiClient(client, prefs, auth)).set(false, testSignIn())

        service().registerWith("fcm-1")

        assertFalse(registers.single().getBoolean("bulletin_push_enabled"))
    }
}
