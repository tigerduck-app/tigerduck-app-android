package org.ntust.app.tigerduck.push

import android.app.Application
import android.content.Context
import androidx.work.Configuration
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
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
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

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

    /** Each registration's and preferences PATCH's arrival (`> register`) and answer (`< register`), in order. */
    private val events = CopyOnWriteArrayList<String>()

    // When set, the next registration or PATCH waits at the backend until it completes.
    @Volatile private var heldRegister: CompletableFuture<Unit>? = null
    @Volatile private var heldPatch: CompletableFuture<Unit>? = null

    private fun answer(request: Request): Response {
        val path = request.url.encodedPath
        val body = when {
            path.endsWith("/devices/register") -> {
                registers += JSONObject(Buffer().also { request.body!!.writeTo(it) }.readUtf8())
                events += "> register"
                heldRegister?.also { heldRegister = null }?.get(10, TimeUnit.SECONDS)
                events += "< register"
                """{"device_id":"device-1","push_token_id":1}"""
            }
            path.endsWith("/preferences") -> {
                events += "> patch"
                heldPatch?.also { heldPatch = null }?.get(10, TimeUnit.SECONDS)
                events += "< patch"
                """{"bulletin_push_enabled":false}"""
            }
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
            // The notification permission, which these tests do not read.
            permissionReport = NotificationPermissionReport(
                { null }, { "device-1" }, PushApiClient(client, prefs, auth), { auth.isLoggedIn }, { prefs.hasCompletedOnboarding },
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

    private suspend fun awaitUntil(condition: () -> Boolean) = withContext(Dispatchers.Default) {
        withTimeout(5_000) { while (!condition()) delay(10) }
    }

    private fun switch() = BulletinPushSwitch(context, { "device-1" }, PushApiClient(client, prefs, auth))

    /**
     * A registration that read the switch on, still out as the switch goes off: the change waits for
     * its answer, or the registration could reach the backend after the change and turn it on again.
     */
    @Test
    fun `a change waits for a registration on the wire, which it would undo otherwise`() = runTest {
        assumeFalse(BuildConfig.FLAVOR.equals("fdroid", ignoreCase = true))
        val register = CompletableFuture<Unit>().also { heldRegister = it }
        val service = service()
        service.update("fcm-1")
        awaitUntil { events.contains("> register") }

        val change = async(Dispatchers.Default) { switch().set(false, testSignIn()) }
        withContext(Dispatchers.Default) { delay(300) }
        val sentWhileOut = events.contains("> patch")
        register.complete(Unit)
        change.await()
        service.awaitRegistrations()

        assertFalse("the change went while the registration was out", sentWhileOut)
        assertEquals(listOf("> register", "< register", "> patch", "< patch"), events)
    }

    /** A registration asked for while a change is out goes once it is answered, with the switch as it left it. */
    @Test
    fun `a registration waits for a change on the wire, and carries what it left`() = runTest {
        assumeFalse(BuildConfig.FLAVOR.equals("fdroid", ignoreCase = true))
        val patch = CompletableFuture<Unit>().also { heldPatch = it }
        val change = async(Dispatchers.Default) { switch().set(false, testSignIn()) }
        awaitUntil { events.contains("> patch") }

        val service = service()
        service.update("fcm-1")
        withContext(Dispatchers.Default) { delay(300) }
        patch.complete(Unit)
        change.await()
        service.awaitRegistrations()

        assertEquals(listOf("> patch", "< patch", "> register", "< register"), events)
        assertFalse(registers.single().getBoolean("bulletin_push_enabled"))
    }

    @Test
    fun `a registration after the switch went off carries it off`() = runTest {
        // F-Droid has no push, and its client refuses the switch's change.
        assumeFalse(BuildConfig.FLAVOR.equals("fdroid", ignoreCase = true))
        switch().set(false, testSignIn())

        service().registerWith("fcm-1")

        assertFalse(registers.single().getBoolean("bulletin_push_enabled"))
    }
}
