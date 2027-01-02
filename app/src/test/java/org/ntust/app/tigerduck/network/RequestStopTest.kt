package org.ntust.app.tigerduck.network

import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.ntust.app.tigerduck.auth.PostFailure
import org.ntust.app.tigerduck.browser.MediaStoreDownloadTransfer
import org.ntust.app.tigerduck.browser.PinnedPageCertificate
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.debug.DebugFixtureStore
import org.ntust.app.tigerduck.debug.DemoModeInterceptor
import org.ntust.app.tigerduck.di.NetworkModule
import org.ntust.app.tigerduck.mail.MailBodyImages
import org.ntust.app.tigerduck.mail.MailError
import org.ntust.app.tigerduck.mail.MailErrors
import org.ntust.app.tigerduck.network.tls.PinDocumentClient
import org.ntust.app.tigerduck.shared.RequestStop
import org.ntust.app.tigerduck.shared.RequestsStoppedException
import org.ntust.app.tigerduck.shared.tls.PinPolicy
import org.ntust.app.tigerduck.shared.tls.PinnedTls
import org.ntust.app.tigerduck.shared.tls.PinnedTrustManager
import org.ntust.app.tigerduck.sync.outbox.SendResult
import org.ntust.app.tigerduck.ui.component.NetworkWait
import org.ntust.app.tigerduck.ui.component.ServerKind
import org.ntust.app.tigerduck.ui.component.ServerStatus
import org.ntust.app.tigerduck.ui.component.ServerStatusTracker
import org.ntust.app.tigerduck.ui.component.retryingTransient
import org.ntust.app.tigerduck.util.JvmContext
import org.ntust.app.tigerduck.util.RequestStopRule
import java.io.File
import java.io.IOException
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedTrustManager

/**
 * While a version must be updated nothing leaves the app (#611). Every way out is listed here: each
 * OkHttp client, each socket opened by hand, each WebView and each activity that could show one. A
 * new one fails a test until it is stopped too, or named with the reason it need not be.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RequestStopTest {

    @get:Rule val requests = RequestStopRule()

    @After
    fun tearDown() = ServerStatusTracker.reset()

    // --- the stop itself ---

    private var reached = 0
    private val server = Interceptor { chain ->
        reached++
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("").body("ok".toResponseBody()).build()
    }

    private fun OkHttpClient.get() =
        newCall(Request.Builder().url("https://api.example.test/v4/x").build()).execute().use { it.body.string() }

    @Test
    fun `a stopped request never leaves, and goes again once the stop is lifted`() {
        val client = MailBodyImages.client(null, noDemo).newBuilder().addInterceptor(server).build()
        RequestStop.set(true)

        assertTrue(runCatching { client.get() }.exceptionOrNull() is RequestsStoppedException)
        assertEquals(0, reached)

        RequestStop.set(false)
        assertEquals("ok", client.get())
    }

    @Test
    fun `a request on its way when the stop comes is let finish, and the next is stopped`() {
        val client = MailBodyImages.client(null, noDemo).newBuilder()
            .addInterceptor { chain -> RequestStop.set(true); chain.proceed(chain.request()) }
            .addInterceptor(server).build()
        assertEquals("ok", client.get())
        assertTrue(runCatching { client.get() }.exceptionOrNull() is RequestsStoppedException)
    }

    /** A server on this machine that answers each request with the next of [answers], and says what it was asked. */
    private class LocalServer(private vararg val answers: String, private val onRequest: () -> Unit = {}) : AutoCloseable {
        private val socket = ServerSocket(0, 5, InetAddress.getLoopbackAddress())
        val port get() = socket.localPort
        val asked = CopyOnWriteArrayList<String>()

        init {
            thread(isDaemon = true) {
                runCatching {
                    for (answer in answers) socket.accept().use { client ->
                        val reader = client.getInputStream().bufferedReader()
                        asked += reader.readLine() ?: return@use
                        while (reader.readLine()?.isNotEmpty() == true) Unit
                        onRequest()
                        client.getOutputStream().write("$answer\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                    }
                }
            }
        }

        override fun close() = socket.close()
    }

    /** The app's own check ran before the address was looked up and the connection made, which can take seconds. */
    @Test
    fun `a stop that falls while the connection is made still keeps the request in`() {
        LocalServer("HTTP/1.1 200 OK").use { local ->
            for (builder in listOf(MailBodyImages.client(null, noDemo), PinDocumentClient.newClient())) {
                RequestStop.set(false)
                val client = builder.newBuilder().dns { RequestStop.set(true); listOf(InetAddress.getLoopbackAddress()) }.build()
                val sent = runCatching { client.newCall(Request.Builder().url("http://school.example.test:${local.port}/a").build()).execute().close() }
                assertTrue("${sent.exceptionOrNull()}", sent.exceptionOrNull() is RequestsStoppedException)
            }
            assertEquals(emptyList<String>(), local.asked)
        }
    }

    /** A sign-in's post went out: where its answer sends it on is the end of the same request. */
    @Test
    fun `a request already answered with a redirect is let finish`() {
        LocalServer("HTTP/1.1 302 Found\r\nLocation: /b", "HTTP/1.1 200 OK", onRequest = { RequestStop.set(true) }).use { local ->
            val client = MailBodyImages.client(null, noDemo)
            client.newCall(Request.Builder().url("http://127.0.0.1:${local.port}/a").build()).execute().use { assertEquals(200, it.code) }
            assertEquals(listOf("GET /a HTTP/1.1", "GET /b HTTP/1.1"), local.asked)
        }
    }

    // --- every way out ---

    private val noDemo = DemoModeInterceptor(DebugFixtureStore(JvmContext()))
    private val tls = PinnedTls(PinnedTrustManager(NoTrust, { _, _, _ -> emptyList() }, { PinPolicy(appVersion = 1) }, {}))

    @Test
    fun `every client the app starts carries the stop`() {
        val prefs = AppPreferences(JvmContext())
        val clients = mapOf(
            "the shared one: our backend, course selection, bulletins, crash reports" to NetworkModule.provideOkHttpClient(prefs, noDemo, tls),
            "the school's and Moodle's" to NtustSessionManager(prefs, noDemo, tls).client,
            "a mail's images" to MailBodyImages.client(tls, noDemo),
            "a page's certificate" to PinnedPageCertificate.client(tls, noDemo),
            "the browser's downloads" to MediaStoreDownloadTransfer.client(tls),
            "the pin document" to PinDocumentClient.newClient(),
        )
        clients.forEach { (name, client) ->
            assertEquals(name, 1, client.interceptors.count { it === RequestStop })
            assertEquals(name, 1, client.networkInterceptors.count { it === RequestStop.BeforeFirstHop })
        }
        // The library's is built inside LibraryService, from the pinned builder as the others are.
        assertTrue("pinnedClientBuilder(" in source("shared/LibraryService.kt"))
    }

    @Test
    fun `a call its pins failed is not tried again past the stop`() {
        val chain = MailBodyImages.client(tls, noDemo).interceptors
        val retry = chain.indexOfFirst { it is org.ntust.app.tigerduck.shared.tls.PinMismatchRetry }
        assertTrue("the retry goes through the stop again", retry in 0 until chain.indexOf(RequestStop))
    }

    @Test
    fun `only the two builders start a client, and both add the stop`() {
        val starts = Regex("""OkHttpClient\s*\.\s*Builder\s*\(\s*\)|OkHttpClient\s*\(\s*\)""")
        assertEquals(
            setOf("shared/tls/PinnedHttp.kt", "network/tls/PinDocumentClient.kt"),
            sources.filterValues(starts::containsMatchIn).keys,
        )
        for (file in listOf("shared/tls/PinnedHttp.kt", "network/tls/PinDocumentClient.kt")) {
            assertTrue(file, "addInterceptor(RequestStop)" in source(file))
            assertTrue(file, "addNetworkInterceptor(RequestStop.BeforeFirstHop)" in source(file))
        }
    }

    /** `GET /v4/app-home` is what frees the app again, and the only request that goes out meanwhile. */
    @Test
    fun `only app-home's client leaves the stop out, and it sends nothing else`() {
        assertEquals(setOf("apphome/AppHomeStore.kt"), sources.filterValues { Regex("""nterceptors\(\)\s*(\.(remove|clear|retain|set)|-=)""").containsMatchIn(it) }.keys)
        assertEquals(1, Regex("""@(GET|POST|PUT|PATCH|DELETE)\(""").findAll(source("apphome/AppHomeApi.kt")).count())
        assertEquals("nothing sent by hand", 0, Regex("""newCall\(""").findAll(source("apphome/AppHomeStore.kt")).count())
    }

    @Test
    fun `every socket opened without a client asks first`() {
        val opens = Regex("""\bSocket\(\)|InetAddress\.|\bIMAPStore\(|\bSMTPTransport\(|\.getStore\(|\.getTransport\(|DownloadManager|URLConnection\)?\.connect|\.openConnection|\.openStream\(""")
        val files = sources.filterValues(opens::containsMatchIn)
        assertEquals(setOf("mail/imap/AngusMailSessionFactory.kt", "mail/smtp/MailTransport.kt", "mail/MailConnectionProbe.kt"), files.keys)
        files.forEach { (path, text) -> assertTrue(path, "RequestStop.check()" in text) }
        // Every command of a session asks, between two of one hold too; a move or an append is one.
        val session = source("mail/imap/AngusMailSession.kt")
        assertTrue(Regex("""fun <T> io\(block: \(\) -> T\): T = try \{\s*RequestStop\.check\(\)""").containsMatchIn(session))
        val unasked = session.split("override fun ").drop(1).filterNot { Regex("""\b(io|store\([^{\n]*\)) \{""").containsMatchIn(it) }.map { it.substringBefore('(') }
        assertEquals("only the close goes unasked", listOf("close"), unasked)
        // A connection held open is no new one: each request on it asks.
        assertTrue("RequestStop.check()" in source("mail/SessionHolder.kt"))
    }

    /** A page of the app's is gone with the app under the update page; the browser's activity closes. */
    @Test
    fun `every WebView goes with its page, or loads nothing`() {
        assertEquals(
            mapOf(
                "ui/screen/browser/InAppBrowserActivity.kt" to "closesForRequiredUpdate()",
                "ui/screen/mail/MailWebView.kt" to ".destroy()",
                "ui/screen/debug/MoodleSignInPage.kt" to ".destroy()",
                "ui/screen/files/OfficeViewer.kt" to ".destroy()",
                // Makes the ones above.
                "ui/component/NewWebView.kt" to "newWebViewOrNull",
                // Only clears what the browser kept, and is destroyed at once.
                "browser/BrowserData.kt" to "destroy()",
            ).filter { (path, how) -> how in source(path) }.keys,
            sources.filterValues { Regex("""\bWebView\([\w.]+\)""").containsMatchIn(it) }.keys,
        )
    }

    /** Whatever opens them: the launcher, a link, a shortcut, a widget, a notification, the share sheet. */
    @Test
    fun `every activity shows the update page or closes for it`() {
        val declared = listOf("src/main", "src/play", "src/debug", "src/fdroid").map { File(it, "AndroidManifest.xml") }.filter { it.isFile }
            .flatMap { Regex("""<activity\s+android:name="org\.ntust\.app\.tigerduck\.([\w.]+)"""").findAll(it.readText()).map { m -> m.groupValues[1] } }
        assertEquals(
            setOf("MainActivityHost", "ui.screen.browser.InAppBrowserActivity", "widget.WidgetClassTableActivity", "ui.screen.files.FileViewerActivity"),
            declared.toSet(),
        )
        declared.forEach { name ->
            val text = sources.values.single { Regex("""class ${name.substringAfterLast('.')}\b.*Activity\(\)""").containsMatchIn(it) }
            val how = if (name == "MainActivityHost") "RequiredUpdateWall" else "closesForRequiredUpdate()"
            assertTrue("$name has no $how", how in text)
        }
        // And nothing is drawn over it from outside the wall.
        val root = source("MainActivity.kt").substringAfter("private fun AppRoot()").substringBefore("\n    }\n")
        assertTrue(root.indexOf("RequiredUpdateWall {") in 0 until root.indexOf("AppNavigation("))
    }

    @Test
    fun `the app is judged before anything of it runs`() {
        val onCreate = source("TigerDuckApp.kt").substringAfter("override fun onCreate() {")
        // But where nothing of it runs at all: the process a RAR archive is read in.
        val isolated = """(if \(android\.os\.Process\.isIsolated\(\)\) return[^\n]*\s*)"""
        assertTrue(Regex("""^\s*$isolated?super\.onCreate\(\)\s*(//[^\n]*\s*)*requiredUpdate\.start\(\)""").containsMatchIn(onCreate))
    }

    // --- what a stopped request counts as ---

    private val stoppedError = RequestsStoppedException()

    @Test
    fun `it is called off, however it is wrapped, never a failure to ask again or an answer`() {
        val wraps = listOf(
            stoppedError,
            SsoLoginError.NetworkError(stoppedError),
            CourseServiceError.NetworkError(stoppedError),
            IOException("sign-in form not sent", stoppedError),
        )
        for (error in wraps) {
            assertTrue("$error", isCancellation(error))
            assertFalse("$error", isTransientFailure(error))
            assertFalse("$error", isOffline(error))
            assertNull("no count toward the password's wait: $error", PostFailure.afterPost(error))
        }
    }

    @Test
    fun `a queued write waits uncounted, and mail has no server rather than a wrong password`() {
        assertSame(SendResult.Retry, SendResult.afterFailure(stoppedError))
        assertTrue(MailErrors.classify(stoppedError) is MailError.Network)
        assertTrue(MailErrors.classifyLogin(stoppedError) is MailError.Network)
    }

    @Test
    fun `no server turns red meanwhile`() {
        ServerStatusTracker.set(ServerStatus.OK, ServerKind.COURSE_SELECTION)
        RequestStop.set(true)
        ServerStatusTracker.set(ServerStatus.FAILED, ServerKind.COURSE_SELECTION)
        ServerStatusTracker.moodleFailed(stoppedError)
        assertEquals(ServerStatus.OK, ServerStatusTracker.status(ServerKind.COURSE_SELECTION))
        assertEquals(ServerStatus.UNKNOWN, ServerStatusTracker.status(ServerKind.MOODLE))
        RequestStop.set(false)
        ServerStatusTracker.set(ServerStatus.FAILED, ServerKind.COURSE_SELECTION)
        assertEquals(ServerStatus.FAILED, ServerStatusTracker.status(ServerKind.COURSE_SELECTION))
    }

    @Test
    fun `a retry's wait ends as the stop comes, in the failure met`() = runTest {
        var asked = 0
        val request = async {
            runCatching { retryingTransient(ServerKind.MOODLE) { asked++; throw SocketTimeoutException("timeout") } }
        }
        advanceTimeBy(1_500)
        assertEquals(2, asked)
        RequestStop.set(true)
        runCurrent()

        assertTrue(request.isCompleted)
        assertEquals(1_500L, currentTime)
        assertEquals("nothing asked again", 2, asked)
        assertNull(ServerStatusTracker.retrying.value[ServerKind.MOODLE])
    }

    @Test
    fun `nor does a wait for the network go on`() = runTest {
        val online = async { NetworkWait(now = { currentTime }) { false }.online() }
        advanceTimeBy(500)
        RequestStop.set(true)
        runCurrent()
        assertTrue(online.isCompleted)
        assertEquals(false, online.await())
    }

    private val sources: Map<String, String> =
        listOf("src/main/java", "src/play/java", "src/fdroid/java", "src/debug/java", "../shared/src/main/java")
            .map(::File).filter { it.isDirectory }
            .flatMap { root -> root.walkTopDown().filter { it.extension == "kt" }.toList() }
            // Without comments, which name what the code must not do.
            .associate { it.invariantSeparatorsPath.substringAfter("/org/ntust/app/tigerduck/") to it.readText().replace(COMMENT, "") }

    private fun source(path: String): String = sources.getValue(path)

    private object NoTrust : X509ExtendedTrustManager() {
        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket?) = Unit
        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine?) = Unit
        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket?) = Unit
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine?) = Unit
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    private companion object {
        val COMMENT = Regex("""(?s:/\*.*?\*/)|(?m:^\s*//.*$)""")
    }
}
