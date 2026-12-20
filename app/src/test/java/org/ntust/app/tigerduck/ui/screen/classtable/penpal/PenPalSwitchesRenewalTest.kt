package org.ntust.app.tigerduck.ui.screen.classtable.penpal

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.ntust.app.tigerduck.auth.AuthTokenManager
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.V3TokenStore
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.mail.MainDispatcherRule
import org.ntust.app.tigerduck.network.resolveAnnouncementEndpoint
import org.ntust.app.tigerduck.penpal.PenPalChanges
import org.ntust.app.tigerduck.penpal.PenPalClient
import org.ntust.app.tigerduck.penpal.PenPalShared
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.MING
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.penPal
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.PenPalSwitchesViewModel.Failure
import org.ntust.app.tigerduck.util.JvmContext
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A pen pal's page whose change first renews the session it goes with, through the real token
 * manager and client (#956): the access token is in its last seconds, and the phone has a network.
 * A renewal that never reached the backend is the network's failure; one the backend answered is
 * the change's own.
 */
class PenPalSwitchesRenewalTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val context: Context = JvmContext()
    private val now = 1_800_000_000_000L
    private val list = ImportedClassTableStore(
        { File(context.noBackupFilesDir, "imported_class_tables.json") }, { "B11300000" }, Dispatchers.Unconfined,
    )

    /** The paths the backend was asked for. */
    private val asked = CopyOnWriteArrayList<String>()

    /**
     * A backend in place of the network that answers every request [status], but a refresh, which
     * gets no answer when [refreshes] is false, as one that timed out after it went out.
     */
    private fun answering(status: Int, refreshes: Boolean = true) = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val path = chain.request().url.encodedPath
            asked += path
            if (!refreshes && path.endsWith("/auth/refresh")) throw SocketTimeoutException("timeout")
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(status)
                .message("")
                .body("""{"error": "internal_error", "message": "?"}""".toResponseBody("application/json".toMediaType()))
                .build()
        }
        .build()

    /**
     * The page of the pen pal [MING], whose changes go to [baseUrl] through [client] under a
     * session whose access token has 10 s left, so each renews it first. A renewal refused, or with
     * no answer, is followed by a sign-in through `login`, as StoredAccountSignIn's.
     */
    private fun page(baseUrl: String, client: OkHttpClient): PenPalSwitchesViewModel {
        val prefs = AppPreferences(context).apply { announcementApiBaseUrlOverride = baseUrl }
        // Never the real backend.
        assertTrue(resolveAnnouncementEndpoint(prefs).overrideApplied)
        val tokens = V3TokenStore(context.getSharedPreferences("v3-tokens-pen-pal-renewal-test", Context.MODE_PRIVATE))
        tokens.save("access-1", "refresh-1", now + 10_000)
        val manager = AuthTokenManager(tokens, client, prefs, "device-1", now = { now })
        manager.signInWithStoredAccount = { signIn ->
            runCatching { manager.login("B11300000", "moodle", null, signIn = signIn) }
                .fold({ AuthTokenManager.SignInAttempt.SIGNED_IN }, { AuthTokenManager.SignInAttempt.FAILED })
        }
        val signIn = manager.session.signIns.current
        runBlocking { list.update(signIn) { listOf(penPal(MING)) } }
        val changes = PenPalChanges(PenPalClient(client, prefs, manager) { false }, covers = { false }, store = list, readListAgain = {})
        return PenPalSwitchesViewModel(MING, list, changes, { signIn }, { true }, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
    }

    @Test
    fun `a renewal the backend refused the connection for says the network failed, for a switch and an end`() {
        // Closed again at once, so nothing listens on the port and the connect is refused.
        val port = ServerSocket(0, 50, InetAddress.getLoopbackAddress()).use { it.localPort }
        val viewModel = page("http://127.0.0.1:$port/api", OkHttpClient())

        // The failure is set in the change itself; the switches shown are derived on the main thread
        // after it, which PenPalSwitchesViewModelTest holds.
        runBlocking { viewModel.set(PenPalShared.CLUBS, true)?.join() }
        assertEquals(Failure.OFFLINE, viewModel.failure.value)

        viewModel.dismissFailed()
        runBlocking { viewModel.end()?.join() }
        assertEquals(Failure.OFFLINE, viewModel.failure.value)
        assertFalse(viewModel.gone.value)
    }

    @Test
    fun `a renewal the backend answered with an error says the change or the end failed`() {
        for (status in listOf(500, 401)) {
            asked.clear()
            val viewModel = page("http://127.0.0.1:9/api", answering(status))

            runBlocking { viewModel.set(PenPalShared.CLUBS, true)?.join() }
            assertEquals("HTTP $status", Failure.CHANGE, viewModel.failure.value)

            viewModel.dismissFailed()
            runBlocking { viewModel.end()?.join() }
            assertEquals("HTTP $status", Failure.END, viewModel.failure.value)
            // No change goes without a session.
            assertTrue("HTTP $status: $asked", asked.none { it.contains("pen-pals") })
        }
    }

    /** The backend answered the sign-in after a renewal with no answer: it was reached (#956). */
    @Test
    fun `a sign-in the backend answered after a renewal with no answer says the change or the end failed`() {
        for (status in listOf(401, 503)) {
            asked.clear()
            val viewModel = page("http://127.0.0.1:9/api", answering(status, refreshes = false))

            runBlocking { viewModel.set(PenPalShared.CLUBS, true)?.join() }
            assertEquals("HTTP $status: $asked", Failure.CHANGE, viewModel.failure.value)

            viewModel.dismissFailed()
            runBlocking { viewModel.end()?.join() }
            assertEquals("HTTP $status", Failure.END, viewModel.failure.value)
            assertTrue("HTTP $status: $asked", asked.any { it.endsWith("/auth/login") })
            assertTrue("HTTP $status: $asked", asked.none { it.contains("pen-pals") })
        }
    }
}
