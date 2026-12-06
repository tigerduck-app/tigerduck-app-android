package org.ntust.app.tigerduck.apphome

import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.util.JvmContext
import java.io.IOException

/**
 * A launch or a return to the app: the app-home answer revalidated, then the Default icon handed a
 * fresh answer's order (MOCK-SPEC 3.5), as the iPhone's scene activation, and nothing before
 * onboarding ends.
 */
class AppHomeRefreshTest {

    private val context = JvmContext()
    private val prefs = context.getSharedPreferences("app_home_refresh_test", 0)
    private var now = 1_796_169_600_000L
    private var onboarded = true
    private var calls = 0
    private val followed = mutableListOf<List<String>>()

    /** The status the server answers with, or null for a failure. */
    private var status: Int? = 200

    private val client = OkHttpClient.Builder()
        .addInterceptor { chain ->
            calls++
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

    private fun refresh() = AppHomeRefresh(store, { onboarded }) { followed += it }

    @Test
    fun `nothing is fetched or followed before onboarding ends`() = runTest {
        onboarded = false

        refresh().run()

        assertEquals(0, calls)
        assertEquals(emptyList<List<String>>(), followed)
    }

    @Test
    fun `each launch or return revalidates and hands Default a fresh answer's order`() = runTest {
        refresh().run()
        status = 304
        refresh().run()

        assertEquals(2, calls)
        assertEquals(listOf(listOf("TigerDuckChristmas"), listOf("TigerDuckChristmas")), followed)
    }

    @Test
    fun `offline, a fresh answer is still followed, and one past its seven days is not`() = runTest {
        refresh().run()
        status = null

        now += SEVEN_DAYS - 1
        refresh().run()
        now += 1
        refresh().run()

        assertEquals(listOf(listOf("TigerDuckChristmas"), listOf("TigerDuckChristmas")), followed)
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

    private companion object {
        const val SEVEN_DAYS = 7L * 24 * 60 * 60 * 1000
        const val ANSWER = """{"greetings":[],"icon_order":["TigerDuckChristmas"],"fetched_at":"2026-12-02T00:00:00Z"}"""
    }
}
