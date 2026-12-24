package org.ntust.app.tigerduck.apphome

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.ntust.app.tigerduck.appicon.AppIcon
import org.ntust.app.tigerduck.appicon.showKeptIcon
import org.ntust.app.tigerduck.data.preferences.AppIconPreference
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.CredentialManager
import org.ntust.app.tigerduck.data.preferences.finishedCurrentOnboarding
import org.ntust.app.tigerduck.shared.RequestStop
import org.ntust.app.tigerduck.ui.FullReset
import org.ntust.app.tigerduck.util.JvmContext
import java.io.IOException
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.ntust.app.tigerduck.util.RequestStopRule

/**
 * A launch or a return to the app: the app-home answer revalidated, then the Default icon handed a
 * fresh answer's order (MOCK-SPEC 3.5), as the iPhone's scene activation, and nothing before
 * onboarding ends, nor after a full reset that came while the answer was on its way.
 */
class AppHomeRefreshTest {
    @get:Rule val stop = RequestStopRule()


    private val context = JvmContext()
    private val prefs = context.getSharedPreferences("app_home_refresh_test", 0)
    private val icon = AppIconPreference(context.getSharedPreferences("icon_refresh_test", 0))
    private var now = 1_796_169_600_000L
    private var onboarded = true
    private var calls = 0

    /** The status the server answers with, or null for a failure. */
    private var status: Int? = 200

    /** Run as the server answers, before it does, as a response held up on the network. */
    private var whileAnswering: () -> Unit = {}

    private val client = OkHttpClient.Builder()
        .addInterceptor { chain ->
            calls++
            whileAnswering()
            val code = status ?: throw IOException("offline")
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("answer")
                .header("ETag", "W/\"1\"")
                .body((if (code == 200) ANSWER else "").toResponseBody("application/json".toMediaType()))
                .build()
        }
        .build()

    private val store = AppHomeStore(prefs, client, { "https://api.example.test/v4" }, "4.1.1", { now })

    private fun refresh() = AppHomeRefresh(store, { onboarded }, icon)

    @Test
    fun `nothing is fetched or followed before onboarding ends`() = runTest {
        onboarded = false

        refresh().run()

        assertEquals(0, calls)
        assertNull(icon.appliedOrder.value)
    }

    @Test
    fun `each launch or return revalidates and hands Default a fresh answer's order`() = runTest {
        refresh().run()
        assertEquals(listOf("TigerDuckChristmas"), icon.appliedOrder.value)
        icon.follow(emptyList())
        status = 304
        refresh().run()

        assertEquals(2, calls)
        assertEquals("the 304's answer is followed again", listOf("TigerDuckChristmas"), icon.appliedOrder.value)
    }

    @Test
    fun `offline, a fresh answer is still followed, and one past its seven days is not`() = runTest {
        refresh().run()
        status = null

        icon.follow(emptyList())
        now += SEVEN_DAYS - 1
        refresh().run()
        assertEquals(listOf("TigerDuckChristmas"), icon.appliedOrder.value)

        icon.follow(emptyList())
        now += 1
        refresh().run()
        assertEquals(emptyList<String>(), icon.appliedOrder.value)
    }

    /**
     * The gate the app runs with: an install that finished an older wizard is shown it again
     * (AppState.needsOnboardingRerun), and a new icon then could close it before it ends.
     */
    @Test
    fun `nothing is fetched or switched while the wizard of this build is still to be finished`() = runTest {
        val app = AppPreferences(context)
        val refresh = AppHomeRefresh(store, app)

        refresh.run()
        app.hasCompletedOnboarding = true
        app.onboardingVersion = AppPreferences.ONBOARDING_VERSION - 1
        refresh.run()
        assertEquals("the wizard again for an older revision", 0, calls)
        assertNull(app.appIcon.appliedOrder.value)

        app.onboardingVersion = AppPreferences.ONBOARDING_VERSION
        refresh.run()
        assertEquals(1, calls)
        assertEquals(listOf("TigerDuckChristmas"), app.appIcon.appliedOrder.value)
    }

    /**
     * The wizard's end brings no return to the app, so it asks itself (#611): the first one's, a
     * rerun's, and one after a full reset. The icon order waits for the next return, as a new icon
     * could close the window the wizard ended in.
     */
    @Test
    fun `the wizard's end fetches the answer at once, and leaves the icon to the next return`() = runTest {
        val app = AppPreferences(context)
        val refresh = AppHomeRefresh(store, app)
        refresh.afterWizard()
        assertEquals("never before it is finished", 0, calls)

        app.hasCompletedOnboarding = true
        app.onboardingVersion = AppPreferences.ONBOARDING_VERSION - 1
        refresh.run()
        refresh.afterWizard()
        assertEquals("nor while it is shown again", 0, calls)

        app.onboardingVersion = AppPreferences.ONBOARDING_VERSION
        refresh.afterWizard()
        assertEquals(1, calls)
        assertEquals("fetched", listOf("TigerDuckChristmas"), store.fresh()?.iconOrder)
        assertNull("not followed", app.appIcon.appliedOrder.value)

        refresh.run()
        assertEquals(listOf("TigerDuckChristmas"), app.appIcon.appliedOrder.value)
    }

    @Test
    fun `the end of the wizard a full reset sent the student back to fetches again`() = runBlocking {
        val app = finishedApp()
        val refresh = AppHomeRefresh(store, app)
        refresh.run()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            fullReset(app).start(scope) {}.join()
        } finally {
            scope.cancel()
        }
        refresh.afterWizard()
        assertEquals("back in the wizard", 1, calls)

        val finished = finishedApp()
        AppHomeRefresh(store, finished).afterWizard()
        assertEquals(2, calls)
        assertNull(finished.appIcon.appliedOrder.value)
    }

    /**
     * A full reset while the answer is on its way: the reset clears the pick and the order and
     * sends the student back to the wizard. The answer that lands after it applies nothing, so the
     * launcher stays on the build's own icon and the wizard's window stays open.
     */
    @Test
    fun `an answer that lands after a full reset switches nothing and leaves the order cleared`() = runBlocking {
        val app = finishedApp()
        val answered = holdTheAnswer()
        val switched = Collections.synchronizedList(mutableListOf<AppIcon>())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope.showKeptIcon(app.appIcon) { shown -> (shown != AppIcon.DEFAULT).also { if (it) switched += shown } }
        try {
            val refreshing = scope.launch { AppHomeRefresh(store, app).run() }
            assertTrue("the request is out", answered.first.await(5, TimeUnit.SECONDS))

            fullReset(app).start(scope) {}.join()
            assertFalse("back to the wizard", app.finishedCurrentOnboarding)
            answered.second.countDown()
            refreshing.join()

            assertNull(app.appIcon.appliedOrder.value)
            assertNull(context.getSharedPreferences("tigerduck_prefs", 0).getString("appIconOrder", null))
            assertEquals(emptyList<AppIcon>(), switched.toList())
        } finally {
            answered.second.countDown()
            scope.cancel()
        }
    }

    /** As above, with the wizard finished again before the answer lands: it is still not applied. */
    @Test
    fun `an answer asked for before a full reset is not applied after it, the wizard done again or not`() = runBlocking {
        val app = finishedApp()
        val answered = holdTheAnswer()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val refreshing = scope.launch { AppHomeRefresh(store, app).run() }
            assertTrue("the request is out", answered.first.await(5, TimeUnit.SECONDS))

            fullReset(app).start(scope) {}.join()
            app.hasCompletedOnboarding = true
            app.onboardingVersion = AppPreferences.ONBOARDING_VERSION
            answered.second.countDown()
            refreshing.join()

            assertNull(app.appIcon.appliedOrder.value)
            AppHomeRefresh(store, app).run()
            assertEquals("the next return applies it", listOf("TigerDuckChristmas"), app.appIcon.appliedOrder.value)
        } finally {
            answered.second.countDown()
            scope.cancel()
        }
    }

    private fun finishedApp() = AppPreferences(context).apply {
        hasCompletedOnboarding = true
        onboardingVersion = AppPreferences.ONBOARDING_VERSION
    }

    /** The first request is held until the second latch opens; the first latch opens as it goes out. */
    private fun holdTheAnswer(): Pair<CountDownLatch, CountDownLatch> {
        val out = CountDownLatch(1)
        val release = CountDownLatch(1)
        whileAnswering = {
            if (out.count > 0) {
                out.countDown()
                release.await(10, TimeUnit.SECONDS)
            }
        }
        return out to release
    }

    /** The app's full reset over these preferences, its sign-outs and other stores left out. */
    private fun fullReset(app: AppPreferences) = FullReset(
        signOut = {},
        wiped = {},
        clearCaches = {},
        credentials = CredentialManager(context.getSharedPreferences("credentials_refresh_test", Context.MODE_PRIVATE)),
        prefs = app,
        publishLibraryCredentialsToWatch = {},
        clearBrowser = {},
    )

    private companion object {
        const val SEVEN_DAYS = 7L * 24 * 60 * 60 * 1000
        const val ANSWER = """{"greetings":[],"icon_order":["TigerDuckChristmas"],"fetched_at":"2026-12-02T00:00:00Z"}"""
    }

    /**
     * A wizard shown again by an update over a stored minimum (#611): the page that blocks the app
     * covers the wizard, so without this nothing could free it but the store. The device asked this
     * backend before, or nothing would block it.
     */
    @Test
    fun `while the app is blocked the answer that can free it is asked for, wizard or not, and no icon follows`() = runTest {
        onboarded = false
        RequestStop.set(true)

        refresh().run()

        assertEquals(1, calls)
        assertNull(icon.appliedOrder.value)
    }
}
