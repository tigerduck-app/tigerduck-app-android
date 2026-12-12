package org.ntust.app.tigerduck.ui.screen.announcements

import android.Manifest
import android.app.Application
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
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
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.BuildConfig
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.auth.AuthTokenManager
import org.ntust.app.tigerduck.data.BulletinRepository
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.V3TokenStore
import org.ntust.app.tigerduck.network.BulletinApiClient
import org.ntust.app.tigerduck.network.resolveAnnouncementEndpoint
import org.ntust.app.tigerduck.notification.AppPermission
import org.ntust.app.tigerduck.notification.SystemPermissions
import org.ntust.app.tigerduck.push.BulletinPushSwitch
import org.ntust.app.tigerduck.push.PushApiClient
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The device's bulletin push switch on top of the bulletin notifications page, as iOS's
 * `BulletinPushSection` (`Features/Bulletins/BulletinNotificationSettingsView.swift`): turning it on
 * asks for the notification permission first, a change the backend did not take leaves the switch
 * as it was and says so, and the rules show only while it is on. F-Droid has no push and shows its
 * notice instead.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class BulletinPushSectionTest {

    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val context = RuntimeEnvironment.getApplication()
    private val prefs = AppPreferences(context).apply { announcementApiBaseUrlOverride = "http://127.0.0.1:9/v4" }
    private val fdroid = BuildConfig.FLAVOR.equals("fdroid", ignoreCase = true)

    /** The PATCHes of the device's preferences, each body as sent. */
    private val patches = CopyOnWriteArrayList<JSONObject>()

    /** The answers to the next PATCHes, in order; a refusal when none is left. */
    private val answers = ConcurrentLinkedQueue<String>()

    private val client = OkHttpClient.Builder().addInterceptor { chain -> answer(chain.request()) }.build()

    /** The PATCHes the backend has answered. */
    private val patchesAnswered = AtomicInteger()

    /** When set, the next PATCH waits at the backend, once it is recorded, until this counts down. */
    @Volatile private var heldPatch: CountDownLatch? = null

    private fun holdNextPatch(): CountDownLatch = CountDownLatch(1).also { heldPatch = it; holds += it }

    // Every hold, let go after the test: one a failed test left would keep the switch's process-wide
    // lock (bulletinPushWrites) from the tests after it.
    private val holds = CopyOnWriteArrayList<CountDownLatch>()

    @After
    fun releaseHolds() = holds.forEach(CountDownLatch::countDown)

    private fun answer(request: Request): Response {
        val preferences = request.url.encodedPath.endsWith("/preferences")
        if (preferences) patches += JSONObject(Buffer().also { request.body!!.writeTo(it) }.readUtf8())
        if (preferences) heldPatch?.also { heldPatch = null }?.await(10, TimeUnit.SECONDS)
        val reply = if (preferences) answers.poll() else null
        if (preferences) patchesAnswered.incrementAndGet()
        // Everything else, the rules among them, finds the backend busy: the rules' header still shows.
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(if (reply != null) 200 else 503)
            .message("")
            .body((reply ?: "{}").toResponseBody("application/json".toMediaType()))
            .build()
    }

    // The page on screen, each a view model of its own back stack entry ([store]), as the app builds one.
    private var shown by mutableStateOf<SubscriptionSettingsViewModel?>(null)
    private var store: ViewModelStore? = null
    private lateinit var factory: ViewModelProvider.Factory

    /** Opens the page, with the switch as [pushOn] left it, the app's one switch behind every page opened after. */
    private fun page(pushOn: Boolean = true) {
        // Never the real backend, even past the answering one.
        assertTrue(resolveAnnouncementEndpoint(prefs).overrideApplied)
        val tokens = V3TokenStore(context.getSharedPreferences("v3-tokens-push-section", Context.MODE_PRIVATE))
        tokens.save("access-1", "refresh-1", Long.MAX_VALUE)
        val auth = AuthTokenManager(tokens, client, prefs, "device-1")
        context.getSharedPreferences("push_diagnostics", Context.MODE_PRIVATE).edit()
            .putBoolean("bulletin_push_enabled", pushOn).commit()
        val push = BulletinPushSwitch(context, { "device-1" }, PushApiClient(client, prefs, auth))
        val sessions = testSessions(context)
        factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = SubscriptionSettingsViewModel(
                BulletinApiClient(client, prefs, auth), BulletinRepository(), SystemPermissions(context), sessions.school, push,
            ) as T
        }
        shown = nextPage()
        composeRule.setContent {
            MaterialTheme { shown?.let { vm -> key(vm) { SubscriptionSettingsScreen(signedIn = true, onBack = {}, viewModel = vm) } } }
        }
        composeRule.waitForIdle()
    }

    // Clears the page before, as leaving it does, and builds the next.
    private fun nextPage(): SubscriptionSettingsViewModel {
        store?.clear()
        return ViewModelProvider(ViewModelStore().also { store = it }, factory)[SubscriptionSettingsViewModel::class.java]
    }

    /** The student leaves the page and opens it again. */
    private fun reopen() {
        composeRule.runOnIdle { shown = nextPage() }
        composeRule.waitForIdle()
    }

    private fun text(id: Int) = context.getString(id)

    private fun shows(id: Int) = composeRule.onAllNodesWithText(text(id)).fetchSemanticsNodes().isNotEmpty()

    private fun switch() = composeRule.onNode(isToggleable())

    private fun awaitShown(id: Int, shown: Boolean = true) = composeRule.waitUntil(5_000) { shows(id) == shown }

    @Test
    fun `the switch is on, and the rules show below it`() {
        assumeFalse(fdroid)
        page()

        switch().assertIsOn()
        composeRule.onNodeWithText(text(R.string.bulletin_push_status_label)).assertExists()
        assertTrue(shows(R.string.bulletin_push_footer))
        assertTrue(shows(R.string.bulletin_rules_header))
    }

    @Test
    fun `turning it off tells the backend, and hides the rules`() {
        assumeFalse(fdroid)
        answers += """{"bulletin_push_enabled":false}"""
        page()

        switch().performClick()
        awaitShown(R.string.bulletin_rules_header, shown = false)

        switch().assertIsOff()
        assertEquals(listOf(false), patches.map { it.getBoolean("bulletin_push_enabled") })
        assertEquals(setOf("bulletin_push_enabled"), patches.single().keys().asSequence().toSet())
    }

    @Test
    fun `a change the backend did not take leaves the switch on, and says so`() {
        assumeFalse(fdroid)
        answers += """{"device_id":"device-1"}"""
        page()

        switch().performClick()
        awaitShown(R.string.settings_server_push_update_failed)

        switch().assertIsOn()
        assertTrue(shows(R.string.bulletin_rules_header))
        assertEquals(1, patches.size)
    }

    /**
     * The change outlives the page: one reopened while it is out shows it under way, and shows the
     * refusal that follows; leaving the page that showed it counts as seen.
     */
    @Test
    fun `a page reopened while a change is out shows it, and the refusal that follows`() {
        assumeFalse(fdroid)
        val held = holdNextPatch()
        answers += """{"device_id":"device-1"}"""
        page()

        switch().performClick()
        composeRule.waitUntil(5_000) { patches.isNotEmpty() }
        reopen()
        switch().assertIsNotEnabled()
        held.countDown()
        awaitShown(R.string.settings_server_push_update_failed)

        switch().assertIsOn()
        switch().assertIsEnabled()
        reopen()
        assertFalse("a refusal shown is not shown again", shows(R.string.settings_server_push_update_failed))
    }

    /** A refusal that lands after the page closed shows on the page opened next. */
    @Test
    fun `a refusal that lands with the page closed shows when it opens again`() {
        assumeFalse(fdroid)
        val held = holdNextPatch()
        answers += """{"device_id":"device-1"}"""
        page()

        switch().performClick()
        composeRule.waitUntil(5_000) { patches.isNotEmpty() }
        composeRule.runOnIdle {
            store?.clear()
            shown = null
        }
        held.countDown()
        composeRule.waitUntil(5_000) { patchesAnswered.get() == 1 }
        // Time for the answer to reach the switch, with no page open.
        Thread.sleep(300)
        composeRule.runOnIdle { shown = nextPage() }

        awaitShown(R.string.settings_server_push_update_failed)
        switch().assertIsOn()
    }

    @Test
    fun `turning it on with notifications allowed tells the backend, and shows the rules`() {
        assumeFalse(fdroid)
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        answers += """{"bulletin_push_enabled":true}"""
        page(pushOn = false)
        assertTrue("the rules hide while it is off", !shows(R.string.bulletin_rules_header))

        switch().performClick()
        awaitShown(R.string.bulletin_rules_header)

        switch().assertIsOn()
        assertEquals(listOf(true), patches.map { it.getBoolean("bulletin_push_enabled") })
    }

    /** Notifications not allowed yet: the permission is asked for first, and nothing goes until it is given. */
    @Test
    fun `turning it on without the notification permission asks for it first, and sends nothing`() {
        assumeFalse(fdroid)
        page(pushOn = false)

        switch().performClick()
        composeRule.waitForIdle()

        val asked = shadowOf(composeRule.activity).lastRequestedPermission
        assertTrue(asked?.requestedPermissions.orEmpty().contains(Manifest.permission.POST_NOTIFICATIONS))
        switch().assertIsOff()
        assertTrue(patches.isEmpty())
    }

    /** Leaves the page for another screen, as the settings page opens over it, and comes back. */
    private fun leaveAndReturn() {
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        composeRule.waitForIdle()
    }

    /**
     * Notifications turned down before, so the system no longer asks: the tap opens the settings
     * page, and the switch turns once they are allowed there and the student comes back.
     */
    @Test
    fun `allowed on the settings page the switch opened, it turns on at the return`() {
        assumeFalse(fdroid)
        SystemPermissions(context).recordDeclined(AppPermission.NOTIFICATIONS)
        answers += """{"bulletin_push_enabled":true}"""
        page(pushOn = false)

        switch().performClick()
        composeRule.waitForIdle()
        val sentBeforeAllowed = patches.size
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        leaveAndReturn()
        awaitShown(R.string.bulletin_rules_header)

        assertEquals(0, sentBeforeAllowed)
        switch().assertIsOn()
        assertEquals(listOf(true), patches.map { it.getBoolean("bulletin_push_enabled") })
    }

    /** Back from the settings page without allowing them: nothing goes, and a later return turns nothing on. */
    @Test
    fun `back from the settings page without allowing them, the switch stays off`() {
        assumeFalse(fdroid)
        SystemPermissions(context).recordDeclined(AppPermission.NOTIFICATIONS)
        page(pushOn = false)

        switch().performClick()
        composeRule.waitForIdle()
        leaveAndReturn()
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        leaveAndReturn()

        switch().assertIsOff()
        assertTrue(patches.isEmpty())
    }

    @Test
    fun `on F-Droid the page keeps its notice and has no switch`() {
        assumeTrue(fdroid)
        page()

        assertTrue(shows(R.string.bulletin_fdroid_no_push_title))
        assertTrue(composeRule.onAllNodes(isToggleable()).fetchSemanticsNodes().isEmpty())
    }
}
