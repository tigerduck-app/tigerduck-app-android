package org.ntust.app.tigerduck.network

import android.app.ActivityManager.RunningAppProcessInfo
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A request to our backend made while the student is not using the app says so
 * (`TigerDuck-App-State: background`, #889, tigerduck-backend#353), so the portal's count of active
 * students leaves it out: a periodic or push-started sync, a widget refresh. On screen, and to any
 * other host, nothing is added.
 */
class AppStateHeaderInterceptorTest {

    /** The headers [url]'s GET goes out with, the app [onScreen] or not, with our backend at [backend]. */
    private fun sent(url: String, onScreen: Boolean, backend: String? = BACKEND): Request {
        var seen: Request? = null
        val client = OkHttpClient.Builder()
            .addInterceptor(AppStateHeaderInterceptor(onScreen = { onScreen }, backend = { backend }))
            .addInterceptor { chain ->
                seen = chain.request()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("{}".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        client.newCall(Request.Builder().url(url).build()).execute().close()
        return seen!!
    }

    @Test
    fun `a backend request off screen says it is in the background`() {
        assertEquals("background", sent("$BACKEND/sync?since_revision=12", onScreen = false).header("TigerDuck-App-State"))
    }

    @Test
    fun `a backend request on screen adds nothing`() {
        assertNull(sent("$BACKEND/sync?since_revision=12", onScreen = true).header("TigerDuck-App-State"))
    }

    @Test
    fun `the school, Moodle and the library never get it`() {
        for (url in listOf("https://ssoam.ntust.edu.tw/login", "https://moodle2.ntust.edu.tw/webservice/rest/server.php", "https://api.lib.ntust.edu.tw/x")) {
            assertNull(url, sent(url, onScreen = false).header("TigerDuck-App-State"))
        }
    }

    @Test
    fun `with no backend address to compare, nothing is added`() {
        assertNull(sent("$BACKEND/sync", onScreen = false, backend = null).header("TigerDuck-App-State"))
        assertNull(sent("$BACKEND/sync", onScreen = false, backend = "").header("TigerDuck-App-State"))
    }

    @Test
    fun `the shared client carries it, after the demo's refusal`() {
        // Code only: a line commented out does not count.
        val module = File("src/main/java/org/ntust/app/tigerduck/di/NetworkModule.kt").readLines()
            .filterNot { it.trimStart().startsWith("//") }.joinToString("\n")
        val demo = module.indexOf(".addInterceptor(demoMode)")
        val header = module.indexOf(".addInterceptor(AppStateHeaderInterceptor(prefs))")
        assertTrue("AppStateHeaderInterceptor must sit on the shared client, after demoMode", demo in 0 until header)
    }

    @Test
    fun `only a host or path that is our base's own counts as our backend`() {
        assertTrue(isBackendRequest(BACKEND, BACKEND))
        assertTrue(isBackendRequest(BACKEND, "$BACKEND/sync"))
        assertTrue(isBackendRequest(BACKEND, "$BACKEND?x=1"))
        assertFalse(isBackendRequest(BACKEND, "${BACKEND}0/sync"))
        assertFalse(isBackendRequest("https://api.tigerduck.example", "https://api.tigerduck.example.other.net/sync"))
    }

    @Test
    fun `the foreground and a visible screen are on screen, never a service, a worker or a cached process`() {
        assertTrue(isOnScreen(RunningAppProcessInfo.IMPORTANCE_FOREGROUND))
        assertTrue(isOnScreen(RunningAppProcessInfo.IMPORTANCE_VISIBLE))
        assertFalse(isOnScreen(RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE))
        assertFalse(isOnScreen(RunningAppProcessInfo.IMPORTANCE_SERVICE))
        assertFalse(isOnScreen(RunningAppProcessInfo.IMPORTANCE_CACHED))
    }

    private companion object {
        const val BACKEND = "https://api.tigerduck.example/v4"
    }
}
