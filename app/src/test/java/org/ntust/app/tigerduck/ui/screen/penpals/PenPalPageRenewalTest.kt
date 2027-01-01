package org.ntust.app.tigerduck.ui.screen.penpals

import android.content.Context
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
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
import org.ntust.app.tigerduck.mail.cancelAndJoinAllBlocking
import org.ntust.app.tigerduck.network.resolveAnnouncementEndpoint
import org.ntust.app.tigerduck.penpal.PenPalChanges
import org.ntust.app.tigerduck.penpal.PenPalClient
import org.ntust.app.tigerduck.penpal.PenPalSwitch
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.MING
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.penPal
import org.ntust.app.tigerduck.penpal.quietListEdits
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
class PenPalPageRenewalTest {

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
     * no answer, is followed by a sign-in through `login`, as StoredAccountSignIn's. Its changes
     * run on [changes], as the app's on its application scope.
     */
    private fun page(baseUrl: String, client: OkHttpClient, changes: CoroutineScope): PenPalPageViewModel {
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
        val penPals = PenPalChanges(PenPalClient(client, prefs, manager) { false }, covers = { false }, store = list, readListAgain = {})
        return PenPalPageViewModel(MING, list, penPals, quietListEdits(list), MutableStateFlow(emptyMap()), { signIn }, { true }, changes)
    }

    /** A switch or an end, each made on a page of its own, so each renews the session itself. */
    private enum class Change(val failed: PenPalChangeFailure) { SWITCH(PenPalChangeFailure.CHANGE), END(PenPalChangeFailure.END) }

    /**
     * Makes [change] on a fresh page whose backend is [client]'s at [baseUrl], with a token of its
     * own and no pause from an earlier change, and says how it failed; [asked] holds its requests.
     */
    private fun failureOf(change: Change, baseUrl: String, client: OkHttpClient): PenPalChangeFailure? {
        asked.clear()
        val changes = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val viewModel = page(baseUrl, client, changes)
        try {
            runBlocking {
                when (change) {
                    Change.SWITCH -> viewModel.set(PenPalSwitch.CLUBS, true)
                    Change.END -> viewModel.end(blocking = false)
                }?.join()
            }
            assertFalse(viewModel.gone.value)
            return viewModel.failure.value
        } finally {
            // The test's Main, an UnconfinedTestDispatcher, runs a coroutine on whatever thread
            // resumes it: the change came back from the client's Dispatchers.IO and ran on there,
            // and so did the page's flows its end woke, still running after the join. One that
            // reached for Main after the rule reset it failed a later runTest in the same JVM
            // (#954). So the page is left, as a screen leaves it, and its changes are stopped,
            // the one still out when a join above did not end included, and the test waits for
            // all of them to end.
            cancelAndJoinAllBlocking(listOf(changes, viewModel.viewModelScope))
        }
    }

    /** What each request the backend was asked for went to, past `/api/`: the renewals and the sign-ins. */
    private fun routes() = asked.map { it.removePrefix("/api/") }

    @Test
    fun `a renewal the backend refused the connection for says the network failed, for a switch and an end`() {
        // Closed again at once, so nothing listens on the port and the connect is refused.
        val port = ServerSocket(0, 50, InetAddress.getLoopbackAddress()).use { it.localPort }
        // The real network, each request noted on its way out.
        val client = OkHttpClient.Builder()
            .addInterceptor { chain -> chain.proceed(chain.request().also { asked += it.url.encodedPath }) }
            .build()

        for (change in Change.entries) {
            assertEquals("$change", PenPalChangeFailure.OFFLINE, failureOf(change, "http://127.0.0.1:$port/api", client))
            assertEquals("$change", listOf("auth/refresh"), routes())
        }
    }

    @Test
    fun `a renewal the backend answered with an error says the change or the end failed`() {
        for (status in listOf(500, 401)) {
            for (change in Change.entries) {
                assertEquals("HTTP $status $change", change.failed, failureOf(change, "http://127.0.0.1:9/api", answering(status)))
                // The renewal, then the sign-in after a refused one; no change goes without a session.
                val sent = if (status == 401) listOf("auth/refresh", "auth/login") else listOf("auth/refresh")
                assertEquals("HTTP $status $change", sent, routes())
            }
        }
    }

    /** The backend answered the sign-in after a renewal with no answer: it was reached (#956). */
    @Test
    fun `a sign-in the backend answered after a renewal with no answer says the change or the end failed`() {
        for (status in listOf(401, 503)) {
            for (change in Change.entries) {
                val failure = failureOf(change, "http://127.0.0.1:9/api", answering(status, refreshes = false))

                assertEquals("HTTP $status $change", change.failed, failure)
                // The renewal and its one resend, then the sign-in.
                assertEquals("HTTP $status $change", listOf("auth/refresh", "auth/refresh", "auth/login"), routes())
            }
        }
    }
}
