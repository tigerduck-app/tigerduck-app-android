package org.ntust.app.tigerduck.push

import android.app.Application
import android.content.Context
import com.google.gson.Gson
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.BuildConfig
import org.ntust.app.tigerduck.appicon.AppIcon
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.DeviceSecretPrefs
import org.ntust.app.tigerduck.network.backend.BackendError
import org.ntust.app.tigerduck.network.backend.BackendException
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The refusal a request of the secret records, when another request bound the secret while it was
 * out: the refusal answered the older one, and the secret owns the registration now.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class DeviceRequestsTest {

    private val context: Application = RuntimeEnvironment.getApplication()
    private val store = DeviceSecretPrefs(context.getSharedPreferences("credentials-requests-test", Context.MODE_PRIVATE))
    private val identity = PushIdentity(AppPreferences(context), context, store) { false }

    // The notification permission as the system reports it to the requests now.
    private var permission: String? = null

    private fun refusal() = BackendException(BackendError(403, "device_secret_invalid"), "anonymous register failed: HTTP 403")

    /** Requests whose first one is answered only after [during] went out and was answered. */
    private fun requests(during: suspend (DeviceRequests) -> Unit): DeviceRequests {
        var first = true
        lateinit var requests: DeviceRequests
        requests = DeviceRequests(identity, { permission }) {
            if (first) {
                first = false
                during(requests)
                throw refusal()
            }
        }
        return requests
    }

    @Test
    fun `a refusal of a request out while another bound the secret is not recorded`() = runBlocking {
        val requests = requests { it.send("fcm-1", serverPushEnabled = true) }

        try {
            requests.send("fcm-2", serverPushEnabled = true)
            fail("the refusal is thrown")
        } catch (e: BackendException) {
            assertEquals(403, e.error.status)
        }

        assertFalse(store.refused)
    }

    @Test
    fun `a refused opt-out out while another request bound the secret is not kept`() = runBlocking {
        val requests = requests { it.send("fcm-1", serverPushEnabled = true) }

        val thrown = runCatching { requests.sendOptOut("fcm-2", serverPushEnabled = false) }.exceptionOrNull()

        assertTrue("got $thrown", thrown is BackendException)
        assertFalse(store.refused)
    }

    @Test
    fun `a refused opt-out on a device that starts over at the next launch is kept`() = runBlocking {
        val requests = requests {}

        requests.sendOptOut("fcm-2", serverPushEnabled = false)

        assertTrue(store.refused)
    }

    /**
     * The version report's registration: the device's version, build and facts, and nothing a
     * registration with a token, a secret or a switch decides, which the backend leaves as it is
     * for a field it is not sent.
     */
    @Test
    fun `a version report carries the device's version and nothing it could change`() {
        val json = Gson().toJsonTree(DeviceRequests(identity, { permission }) {}.versionRequest("zh-Hant-TW")).asJsonObject

        assertEquals(identity.uuid(), json.get("client_device_id").asString)
        assertEquals(BuildConfig.VERSION_NAME, json.get("app_version").asString)
        assertEquals(BuildConfig.VERSION_CODE.toString(), json.get("app_build").asString)
        assertEquals("zh-Hant-TW", json.get("locale").asString)
        assertTrue(json.has("os_version"))
        for (key in listOf("push_token", "device_secret", "cloud_sync_enabled", "server_push_enabled", "bulletin_push_enabled")) {
            assertFalse("$key is not the report's to send", json.has(key))
        }
    }

    /**
     * The icons the build ships (`app_icons`, MOCK-SPEC 3.5), which the portal's Default icon list
     * chooses among: by the iPhone's names, the last part of each alias's, so one order serves both
     * apps; within the backend's limit of 128 names, since 4.30.0, of `A-Z a-z 0-9 _ . -`.
     */
    @Test
    fun `a registration reports the icons the build ships, by name`() {
        val requests = DeviceRequests(identity, { permission }) {}
        val json = Gson().toJsonTree(requests.versionRequest(null)).asJsonObject

        val sent = json.getAsJsonArray("app_icons").map { it.asString }
        assertEquals(listOf("TigerDuck", "Naihu", "TigerDuckChristmas"), sent.take(3))
        assertEquals(68, sent.size)
        sent.forEach { assertTrue(it, Regex("[A-Za-z0-9_.-]{1,64}").matches(it)) }
        val aliases = AppIcon.entries.filter { it != AppIcon.DEFAULT }.map { it.alias.substringAfterLast('.') }
        assertEquals(aliases, sent)
        assertEquals(sent, requests.registerRequest("fcm-1", locale = null).appIcons)
    }

    /**
     * The notification permission goes with the version, so the version report and every
     * registration carry it, as it stands as each is made; none before the app has asked, which the
     * backend reads as no change.
     */
    @Test
    fun `a registration carries the notification permission as it stands, and none before the app asked`() {
        val requests = DeviceRequests(identity, { permission }) {}
        val notAsked = Gson().toJsonTree(requests.versionRequest(null)).asJsonObject

        permission = "denied"
        val refused = requests.registerRequest("fcm-1", locale = null)
        permission = "allowed"

        assertFalse(notAsked.has("notification_permission"))
        assertEquals("denied", refused.notificationPermission)
        assertEquals("allowed", requests.versionRequest(null).notificationPermission)
    }

    @Test
    fun `the account's registration carries the build too`() {
        val request = DeviceRequests(identity, { permission }) {}.registerRequest("fcm-1", locale = null)

        assertEquals(BuildConfig.VERSION_CODE.toString(), request.appBuild)
        assertEquals("fcm-1", request.pushToken?.tokenValue)
    }
}
