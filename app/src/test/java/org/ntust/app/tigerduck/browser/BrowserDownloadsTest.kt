package org.ntust.app.tigerduck.browser

import android.app.Application
import android.net.Uri
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext

/** Which files are saved, the list of downloads, and how a download fetches. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class BrowserDownloadsTest {

    private val guess = { url: String, cd: String?, _: String? -> cd?.substringAfter("filename=")?.trim('"') ?: url.substringAfterLast('/') }
    private val mimes = mapOf("pdf" to "application/pdf")

    private fun plan(url: String, cd: String? = null, mime: String? = null, allowlist: BrowserAllowlist = BrowserAllowlist.DEFAULT, length: Long = -1) =
        BrowserDownloadPlans.plan(url, cd, mime, length, allowlist, guess) { mimes[it] }

    @Test
    fun `a file on an allowlisted https site is saved under the name and type it comes with`() {
        assertEquals(
            DownloadPlan.Save("https://moodle2.ntust.edu.tw/pluginfile.php/1/a.pdf", "week3.pdf", "application/pdf", restriction = BrowserAllowlist.DEFAULT),
            plan("https://moodle2.ntust.edu.tw/pluginfile.php/1/a.pdf", cd = "attachment; filename=\"week3.pdf\"", mime = "application/pdf; charset=binary"),
        )
    }

    @Test
    fun `the developer's Open a page browser saves a file off the allowlist, and its plan says so`() {
        val unrestricted = BrowserAllowlist.DEFAULT.lettingAnyPageIn()
        val plan = plan("https://example.com:8443/a.pdf", allowlist = unrestricted)
        assertEquals(DownloadPlan.Save("https://example.com:8443/a.pdf", "a.pdf", "application/pdf", anyPage = true, restriction = unrestricted), plan)
        assertEquals(false, (plan("https://moodle2.ntust.edu.tw/a.pdf") as DownloadPlan.Save).anyPage)
    }

    @Test
    fun `a generic type takes the name's`() {
        assertEquals("application/pdf", (plan("https://moodle2.ntust.edu.tw/x/notes.pdf", mime = "application/octet-stream") as DownloadPlan.Save).mimeType)
        assertEquals("application/octet-stream", (plan("https://moodle2.ntust.edu.tw/x/blob.bin") as DownloadPlan.Save).mimeType)
    }

    @Test
    fun `a name loses its direction marks, so the name asked about and saved reads as it is`() {
        // With its right-to-left override, "invoice\u202Efdp.apk" reads "invoicekpa.pdf".
        val marks = listOf('\u061C', '\u200E', '\u200F', '\u202A', '\u202B', '\u202C', '\u202D', '\u202E', '\u2066', '\u2067', '\u2068', '\u2069')
        assertEquals("invoicefdp.apk", (plan("https://moodle2.ntust.edu.tw/x", cd = "attachment; filename=\"invoice\u202Efdp.apk\"") as DownloadPlan.Save).fileName)
        assertEquals("a.pdf", (plan("https://moodle2.ntust.edu.tw/x", cd = "attachment; filename=\"a${marks.joinToString("")}.pdf\"") as DownloadPlan.Save).fileName)
        assertEquals("download", (plan("https://moodle2.ntust.edu.tw/x", cd = "attachment; filename=\" \u202E \"") as DownloadPlan.Save).fileName)
        // Not a direction mark: a joiner some scripts need stays.
        assertEquals("\u0915\u094D\u200D.pdf", (plan("https://moodle2.ntust.edu.tw/x", cd = "attachment; filename=\"\u0915\u094D\u200D.pdf\"") as DownloadPlan.Save).fileName)
    }

    @Test
    fun `an empty answer with neither a type nor a name is no file to save`() {
        // A site's sign-in route once signed in, as course evaluation's Home/Login: 200, no body, no Content-Type.
        val login = "https://stuinfosys.ntust.edu.tw/JudgeCourseServ/Home/Login"
        assertEquals(DownloadPlan.Empty, plan(login, length = 0))
        assertEquals(DownloadPlan.Empty, plan(login, mime = "", length = 0))
        assertEquals(DownloadPlan.Empty, plan(login, mime = "application/octet-stream", cd = " ", length = 0))
    }

    @Test
    fun `an empty file that names itself or its type is saved, as is one whose length is not told`() {
        val export = "https://stuinfosys.ntust.edu.tw/export"
        assertTrue(plan(export, cd = "attachment; filename=\"none.csv\"", length = 0) is DownloadPlan.Save)
        assertTrue(plan(export, mime = "text/csv", length = 0) is DownloadPlan.Save)
        assertTrue(plan(export, length = -1) is DownloadPlan.Save)
        assertTrue(plan(export, length = 1) is DownloadPlan.Save)
    }

    @Test
    fun `a file off the allowlist, or not over https, is not saved`() {
        listOf("https://example.com/a.pdf", "http://moodle2.ntust.edu.tw/a.pdf", "blob:https://moodle2.ntust.edu.tw/1", "data:application/pdf;base64,AA==")
            .forEach { assertEquals(it, DownloadPlan.Refused, plan(it)) }
    }

    // ── The list ──────────────────────────────────────────────────────────

    private val save = DownloadPlan.Save("https://moodle2.ntust.edu.tw/a.pdf", "a.pdf", "application/pdf")

    @Test
    fun `a download reports progress and ends done with its file`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val downloads = BrowserDownloads(this) { _, progress ->
            progress(10, 100)
            gate.await()
            progress(100, 100)
            Uri.parse("content://downloads/1")
        }
        val id = downloads.start(save)
        runCurrent()
        assertEquals(BrowserDownload.State.RUNNING, downloads.items.value.single().state)
        assertEquals(10L, downloads.items.value.single().bytes)

        gate.complete(Unit)
        advanceUntilIdle()

        val done = downloads.items.value.single()
        assertEquals(id, done.id)
        assertEquals(BrowserDownload.State.DONE, done.state)
        assertEquals(100L, done.bytes)
        assertEquals(Uri.parse("content://downloads/1"), done.uri)
    }

    @Test
    fun `deleting a download deletes its file and its row, which stays when the file could not go`() = runTest {
        val deleted = mutableListOf<Uri>()
        var refuses = true
        val file = Uri.parse("content://downloads/1")
        val downloads = BrowserDownloads(this, deleteFile = { if (refuses) throw SecurityException("no") else deleted += it }) { _, _ -> file }
        val id = checkNotNull(downloads.start(save))
        advanceUntilIdle()

        downloads.delete(id)
        advanceUntilIdle()
        assertEquals(1, downloads.items.value.size)
        refuses = false
        downloads.delete(id)
        advanceUntilIdle()
        assertEquals(listOf(file), deleted)
        assertEquals(emptyList<BrowserDownload>(), downloads.items.value)
    }

    /** The ids of the finished downloads that show their card. */
    private fun BrowserDownloads.finishedCards() =
        items.value.filter { it.showsCard && it.state != BrowserDownload.State.RUNNING }.map { it.id }

    @Test
    fun `the last download to finish shows its card, and closing it brings up no older one`() = runTest {
        val slow = CompletableDeferred<Uri>()
        val downloads = BrowserDownloads(this) { plan, _ -> if (plan.fileName == "slow.pdf") slow.await() else Uri.parse("content://downloads/1") }
        val first = checkNotNull(downloads.start(save.copy(fileName = "slow.pdf")))
        downloads.start(save)
        advanceUntilIdle()
        val last = checkNotNull(downloads.start(save))
        assertEquals("a running one shows its card", listOf(last, first), downloads.items.value.filter { it.showsCard && it.state == BrowserDownload.State.RUNNING }.map { it.id })
        advanceUntilIdle()
        assertEquals(listOf(last), downloads.finishedCards())

        downloads.closeCard(last)
        assertEquals(emptyList<Long>(), downloads.finishedCards())
        assertEquals("the list keeps them all", 3, downloads.items.value.size)

        // Started first, finished last: news again.
        slow.complete(Uri.parse("content://downloads/2"))
        advanceUntilIdle()
        assertEquals(listOf(first), downloads.finishedCards())
    }

    @Test
    fun `closing the browser closes the finished cards, and not a running download's`() = runTest {
        val never = CompletableDeferred<Uri>()
        var first = true
        val downloads = BrowserDownloads(this) { _, _ -> if (first) Uri.parse("content://downloads/1").also { first = false } else never.await() }
        downloads.start(save)
        advanceUntilIdle()
        val running = downloads.start(save)
        advanceUntilIdle()

        downloads.closeFinishedCards()
        assertEquals(listOf(running), downloads.items.value.filter { it.showsCard }.map { it.id })
        running?.let(downloads::cancel)
        advanceUntilIdle()
    }

    @Test
    fun `a deleted download takes its card with it and brings up no older one`() = runTest {
        val downloads = BrowserDownloads(this) { _, _ -> Uri.parse("content://downloads/1") }
        downloads.start(save)
        advanceUntilIdle()
        val last = checkNotNull(downloads.start(save))
        advanceUntilIdle()

        downloads.delete(last)
        advanceUntilIdle()

        assertEquals(1, downloads.items.value.size)
        assertEquals(emptyList<Long>(), downloads.finishedCards())
    }

    @Test
    fun `a cancelled download's card, once closed, stays closed as its fetch ends`() = runTest {
        val never = CompletableDeferred<Uri>()
        val downloads = BrowserDownloads(this) { _, _ -> never.await() }
        val id = checkNotNull(downloads.start(save))
        runCurrent()

        downloads.cancel(id)
        assertEquals(listOf(id), downloads.finishedCards())
        downloads.closeCard(id)
        advanceUntilIdle()

        assertEquals(emptyList<Long>(), downloads.finishedCards())
    }

    @Test
    fun `a failed download says so and a cancelled one stops`() = runTest {
        val never = CompletableDeferred<Uri>()
        val downloads = BrowserDownloads(this) { plan, _ -> if (plan.fileName == "bad.pdf") throw IOException("x") else never.await() }
        downloads.start(save.copy(fileName = "bad.pdf"))
        val running = downloads.start(save)!!
        advanceUntilIdle()

        downloads.cancel(running)
        advanceUntilIdle()

        val states = downloads.items.value.associate { it.fileName to it.state }
        assertEquals(BrowserDownload.State.FAILED, states["bad.pdf"])
        assertEquals(BrowserDownload.State.CANCELLED, states["a.pdf"])
    }

    @Test
    fun `clearing stops what runs and forgets the list`() = runTest {
        val never = CompletableDeferred<Uri>()
        var stopped = false
        val downloads = BrowserDownloads(this) { _, _ ->
            try {
                never.await()
            } finally {
                stopped = true
            }
        }
        downloads.start(save)
        advanceUntilIdle()

        downloads.clear()
        advanceUntilIdle()

        assertTrue(downloads.items.value.isEmpty())
        assertTrue(stopped)
    }

    @Test
    fun `a page from before a clearing starts no download`() = runTest {
        val downloads = BrowserDownloads(this) { _, _ -> CompletableDeferred<Uri>().await() }
        // The departing student's page, not yet gone, asking after the clearing ended.
        val before = BrowserSession.generation.value
        BrowserSession.end()

        assertNull(downloads.start(save, session = before))
        assertTrue(downloads.items.value.isEmpty())
        assertTrue(downloads.start(save, session = BrowserSession.generation.value) != null)
        downloads.clear()
    }

    @Test
    fun `a clearing waits for a download cancelled just before it to finish stopping`() = runTest {
        val never = CompletableDeferred<Uri>()
        val tidied = CompletableDeferred<Unit>()
        var stopped = false
        val downloads = BrowserDownloads(this) { _, _ ->
            try {
                never.await()
            } finally {
                // Closing its request and deleting the unfinished file, which takes a while.
                withContext(NonCancellable) { tidied.await() }
                stopped = true
            }
        }
        val id = downloads.start(save)!!
        advanceUntilIdle()
        downloads.cancel(id)

        val clearing = launch { downloads.clear() }
        advanceUntilIdle()
        val ended = clearing.isCompleted

        tidied.complete(Unit)
        advanceUntilIdle()
        assertFalse("the clearing waits for the cancelled download", ended)
        assertTrue(clearing.isCompleted)
        assertTrue(stopped)
    }

    private fun TestScope.runCurrent() = testScheduler.runCurrent()

    // ── The fetch ─────────────────────────────────────────────────────────

    private class Hop(val code: Int, val location: String? = null, val body: String = "", val setCookies: List<String> = emptyList())

    /** A client answering each URL from [hops], recording each request's cookie. */
    private fun client(
        hops: Map<String, Hop>,
        sent: MutableList<Pair<String, String?>>,
        onRequest: (String) -> Unit = {},
    ) = OkHttpClient.Builder()
        .followRedirects(false)
        .addInterceptor(Interceptor { chain ->
            val request = chain.request()
            sent += request.url.toString() to request.header("Cookie")
            onRequest(request.url.toString())
            val hop = hops[request.url.toString()] ?: Hop(404)
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(hop.code)
                .message("x")
                .apply {
                    hop.location?.let { header("Location", it) }
                    hop.setCookies.forEach { addHeader("Set-Cookie", it) }
                }
                .body(hop.body.toResponseBody("application/pdf".toMediaType()))
                .build()
        })
        .build()

    private fun transfer(
        hops: Map<String, Hop>,
        sent: MutableList<Pair<String, String?>>,
        saved: MutableList<String>,
        cookies: FakeCookieStore? = null,
        onRequest: (String) -> Unit = {},
    ) = MediaStoreDownloadTransfer(
        context = RuntimeEnvironment.getApplication(),
        allowlist = { BrowserAllowlist.DEFAULT },
        cookieFor = { url -> cookies?.cookieFor(url) ?: if (url.contains("moodle2")) "MoodleSession=abc" else "Other=1" },
        keepCookie = { url, value -> cookies?.keep(url, value) },
        userAgent = { "UA" },
        client = client(hops, sent, onRequest),
        save = { _, _, input, _ ->
            saved += input.readBytes().decodeToString()
            Uri.parse("content://downloads/9")
        },
    )

    @Test
    fun `each hop carries only its own host's cookies`() = runTest(StandardTestDispatcher()) {
        val sent = mutableListOf<Pair<String, String?>>()
        val saved = mutableListOf<String>()
        val hops = mapOf(
            "https://moodle2.ntust.edu.tw/a.pdf" to Hop(303, "https://files.ntust.edu.tw/real.pdf"),
            "https://files.ntust.edu.tw/real.pdf" to Hop(200, body = "PDF"),
        )

        val uri = transfer(hops, sent, saved).download(save) { _, _ -> }

        assertEquals(Uri.parse("content://downloads/9"), uri)
        assertEquals(listOf("PDF"), saved)
        assertEquals(
            listOf("https://moodle2.ntust.edu.tw/a.pdf" to "MoodleSession=abc", "https://files.ntust.edu.tw/real.pdf" to "Other=1"),
            sent,
        )
    }

    /** The browser's cookies, by host, as far as these tests need; [kept] says how many requests had gone when. */
    private class FakeCookieStore(private val sent: List<Pair<String, String?>>) {
        val kept = mutableListOf<String>()
        private val byHost = mutableMapOf("moodle2.ntust.edu.tw" to linkedMapOf("MoodleSession" to "abc"))

        fun keep(url: String, setCookie: String) {
            kept += "after ${sent.size}: $url $setCookie"
            val pair = setCookie.substringBefore(';')
            byHost.getOrPut(url.toHttpUrl().host) { linkedMapOf() }[pair.substringBefore('=')] = pair.substringAfter('=')
        }

        fun cookieFor(url: String): String? =
            byHost[url.toHttpUrl().host]?.entries?.joinToString("; ") { "${it.key}=${it.value}" }?.takeIf { it.isNotEmpty() }
    }

    @Test
    fun `a redirect's cookies go into the browser's, for the address that set them, before the next hop`() = runTest(StandardTestDispatcher()) {
        val sent = mutableListOf<Pair<String, String?>>()
        val store = FakeCookieStore(sent)
        val hops = mapOf(
            "https://moodle2.ntust.edu.tw/a.pdf" to Hop(302, "https://moodle2.ntust.edu.tw/b.pdf", setCookies = listOf("dl=1; Path=/; Secure", "MoodleSession=new; Path=/")),
            "https://moodle2.ntust.edu.tw/b.pdf" to Hop(200, body = "PDF"),
        )

        transfer(hops, sent, mutableListOf(), store).download(save) { _, _ -> }

        assertEquals(
            listOf(
                "after 1: https://moodle2.ntust.edu.tw/a.pdf dl=1; Path=/; Secure",
                "after 1: https://moodle2.ntust.edu.tw/a.pdf MoodleSession=new; Path=/",
            ),
            store.kept,
        )
        assertEquals("https://moodle2.ntust.edu.tw/b.pdf" to "MoodleSession=new; dl=1", sent.last())
    }

    @Test
    fun `one asked for in a browser opened at risk sends none of the browser's cookies, and keeps none`() = runTest(StandardTestDispatcher()) {
        val sent = mutableListOf<Pair<String, String?>>()
        val store = FakeCookieStore(sent)
        val hops = mapOf(
            "https://moodle2.ntust.edu.tw/a.pdf" to Hop(302, "https://moodle2.ntust.edu.tw/b.pdf", setCookies = listOf("MoodleSession=new; Path=/")),
            "https://moodle2.ntust.edu.tw/b.pdf" to Hop(200, body = "PDF"),
        )

        transfer(hops, sent, mutableListOf(), store).download(save.copy(withCookies = false)) { _, _ -> }

        assertEquals(listOf("https://moodle2.ntust.edu.tw/a.pdf" to null, "https://moodle2.ntust.edu.tw/b.pdf" to null), sent)
        assertTrue(store.kept.isEmpty())
        assertEquals("MoodleSession=abc", store.cookieFor("https://moodle2.ntust.edu.tw/"))
    }

    @Test
    fun `one asked for in the links browser carries and keeps that profile's cookies alone, never the app's`() = runTest(StandardTestDispatcher()) {
        val sent = mutableListOf<Pair<String, String?>>()
        val app = FakeCookieStore(sent)
        val links = object : DownloadCookies {
            val kept = mutableListOf<String>()
            override fun cookieFor(url: String): String = if (kept.isEmpty()) "Links=1" else "Links=2"
            override fun keep(url: String, setCookie: String) {
                kept += "$url $setCookie"
            }
        }
        val hops = mapOf(
            "https://moodle2.ntust.edu.tw/a.pdf" to Hop(302, "https://moodle2.ntust.edu.tw/b.pdf", setCookies = listOf("MoodleSession=new; Path=/")),
            "https://moodle2.ntust.edu.tw/b.pdf" to Hop(200, body = "PDF"),
        )

        transfer(hops, sent, mutableListOf(), app).download(save.copy(cookies = links)) { _, _ -> }

        assertEquals(listOf("https://moodle2.ntust.edu.tw/a.pdf" to "Links=1", "https://moodle2.ntust.edu.tw/b.pdf" to "Links=2"), sent)
        assertEquals(listOf("https://moodle2.ntust.edu.tw/a.pdf MoodleSession=new; Path=/"), links.kept)
        assertTrue(app.kept.isEmpty())
        assertEquals("MoodleSession=abc", app.cookieFor("https://moodle2.ntust.edu.tw/"))
    }

    @Test
    fun `a redirect that answers after the sites' data was cleared keeps none of its cookies`() = runTest(StandardTestDispatcher()) {
        val sent = mutableListOf<Pair<String, String?>>()
        val store = FakeCookieStore(sent)
        val hops = mapOf(
            "https://moodle2.ntust.edu.tw/a.pdf" to Hop(302, "https://moodle2.ntust.edu.tw/b.pdf", setCookies = listOf("MoodleSession=old; Path=/")),
            "https://moodle2.ntust.edu.tw/b.pdf" to Hop(200, body = "PDF"),
        )
        // Settings' Storage clears the sites' data, which leaves downloads running, while the
        // first request is out: its answer must not put back a cookie just deleted.
        val clearedMeanwhile = { url: String -> if (url.endsWith("a.pdf")) BrowserSession.end() }

        transfer(hops, sent, mutableListOf(), store, clearedMeanwhile).download(save) { _, _ -> }

        assertEquals(emptyList<String>(), store.kept)
    }

    @Test
    fun `a redirect off the allowlist stops the download before anything goes there`() = runTest(StandardTestDispatcher()) {
        val sent = mutableListOf<Pair<String, String?>>()
        val saved = mutableListOf<String>()
        val hops = mapOf("https://moodle2.ntust.edu.tw/a.pdf" to Hop(302, "https://example.com/steal"))

        try {
            transfer(hops, sent, saved).download(save) { _, _ -> }
            fail("left the allowlist")
        } catch (_: IOException) {
        }

        assertEquals(listOf("https://moodle2.ntust.edu.tw/a.pdf"), sent.map { it.first })
        assertTrue(saved.isEmpty())
    }

    @Test
    fun `a redirect to a school logout stops the download before anything goes there`() = runTest(StandardTestDispatcher()) {
        val sent = mutableListOf<Pair<String, String?>>()
        val saved = mutableListOf<String>()
        val hops = mapOf("https://moodle2.ntust.edu.tw/a.pdf" to Hop(302, "https://ssoam2.ntust.edu.tw/connect/endsession"))

        try {
            transfer(hops, sent, saved).download(save) { _, _ -> }
            fail("went to the logout")
        } catch (_: IOException) {
        }

        assertEquals(listOf("https://moodle2.ntust.edu.tw/a.pdf"), sent.map { it.first })
        assertTrue(saved.isEmpty())
    }

    @Test
    fun `a server error fails the download and saves nothing`() = runTest(StandardTestDispatcher()) {
        val sent = mutableListOf<Pair<String, String?>>()
        val saved = mutableListOf<String>()
        try {
            transfer(mapOf("https://moodle2.ntust.edu.tw/a.pdf" to Hop(500)), sent, saved).download(save) { _, _ -> }
            fail("500 saved")
        } catch (_: IOException) {
        }
        assertTrue(saved.isEmpty())
        assertNull(sent.firstOrNull { it.first.contains("example") })
    }

    @Test
    fun `a download stopped mid-request cancels the call and asks for nothing more`() = runTest {
        val sent = mutableListOf<String>()
        val inFlight = java.util.concurrent.CountDownLatch(1)
        var call: okhttp3.Call? = null
        val client = OkHttpClient.Builder()
            .followRedirects(false)
            .addInterceptor(Interceptor { chain ->
                sent += chain.request().url.toString()
                call = chain.call()
                inFlight.countDown()
                // Waits as a slow server would, until the call is cancelled.
                while (!chain.call().isCanceled()) Thread.sleep(5)
                throw IOException("Canceled")
            })
            .build()
        val transfer = MediaStoreDownloadTransfer(
            context = RuntimeEnvironment.getApplication(),
            allowlist = { BrowserAllowlist.DEFAULT },
            cookieFor = { "MoodleSession=abc" },
            keepCookie = { _, _ -> },
            userAgent = { null },
            client = client,
            save = { _, _, _, _ -> Uri.parse("content://downloads/1") },
        )
        val downloads = BrowserDownloads(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO), transfer = transfer)
        downloads.start(save)
        inFlight.await(5, java.util.concurrent.TimeUnit.SECONDS)

        downloads.clear()

        assertTrue(call!!.isCanceled())
        assertEquals(listOf("https://moodle2.ntust.edu.tw/a.pdf"), sent)
        assertTrue(downloads.items.value.isEmpty())
    }

    @Test
    fun `a download stopped while its body is read cancels the call at once`() = runTest {
        val reading = java.util.concurrent.CountDownLatch(1)
        var call: okhttp3.Call? = null
        val client = OkHttpClient.Builder()
            .followRedirects(false)
            .addInterceptor(Interceptor { chain ->
                call = chain.call()
                val stalled = object : okio.Source {
                    override fun read(sink: okio.Buffer, byteCount: Long): Long {
                        reading.countDown()
                        // A server that sends nothing more, until the call is cancelled.
                        while (!chain.call().isCanceled()) Thread.sleep(5)
                        throw IOException("Canceled")
                    }
                    override fun timeout() = okio.Timeout.NONE
                    override fun close() {}
                }
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body(stalled.buffer().asResponseBody("application/pdf".toMediaType(), -1))
                    .build()
            })
            .build()
        val transfer = MediaStoreDownloadTransfer(
            context = RuntimeEnvironment.getApplication(),
            allowlist = { BrowserAllowlist.DEFAULT },
            cookieFor = { null },
            keepCookie = { _, _ -> },
            userAgent = { null },
            client = client,
            save = { _, _, input, _ ->
                val _ = input.readBytes()
                Uri.parse("content://downloads/1")
            },
        )
        val downloads = BrowserDownloads(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO), transfer = transfer)
        downloads.start(save)
        assertTrue(reading.await(5, java.util.concurrent.TimeUnit.SECONDS))

        val started = System.nanoTime()
        downloads.clear()

        assertTrue(call!!.isCanceled())
        assertTrue("cleared in time", System.nanoTime() - started < 5_000_000_000L)
    }

    /** A pool that is busy when the test says so: what it is handed meanwhile waits, unrun, until [release]. */
    private class BusyPool : CoroutineDispatcher() {
        private val workers = Dispatchers.IO.asExecutor()
        private val waiting = mutableListOf<Runnable>()
        private var busy = false

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            val held = synchronized(waiting) { busy.also { if (it) waiting += block } }
            if (!held) workers.execute(block)
        }

        fun busy(now: Boolean) = synchronized(waiting) { busy = now }

        /** Runs what waited, and from now on whatever comes. */
        fun release() = synchronized(waiting) { busy = false; waiting.toList().also { waiting.clear() } }.forEach(workers::execute)
    }

    @Test
    fun `a download stopped while its pool has no worker free still cancels the call at once`() = runTest {
        val pool = BusyPool()
        val reading = CountDownLatch(1)
        val call = AtomicReference<Call?>()
        // Set when the test ends, so the read below ends too, even for a call the stop never reached.
        val ended = AtomicBoolean(false)
        val client = OkHttpClient.Builder()
            .followRedirects(false)
            .addInterceptor(Interceptor { chain ->
                call.set(chain.call())
                // A worker frees up for the answer...
                pool.busy(false)
                val stalled = object : okio.Source {
                    override fun read(sink: okio.Buffer, byteCount: Long): Long {
                        // ...and is the last: none is free while the body is read.
                        pool.busy(true)
                        reading.countDown()
                        // A server that sends nothing more, until the call is cancelled.
                        while (!chain.call().isCanceled() && !ended.get()) Thread.sleep(5)
                        throw IOException("Canceled")
                    }
                    override fun timeout() = okio.Timeout.NONE
                    override fun close() {}
                }
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body(stalled.buffer().asResponseBody("application/pdf".toMediaType(), -1))
                    .build()
            })
            .build()
        val transfer = MediaStoreDownloadTransfer(
            context = RuntimeEnvironment.getApplication(),
            allowlist = { BrowserAllowlist.DEFAULT },
            cookieFor = { null },
            keepCookie = { _, _ -> },
            // Every worker is busy as the request goes out: nothing handed to the pool then starts before the answer.
            userAgent = {
                pool.busy(true)
                null
            },
            client = client,
            save = { _, _, input, _ ->
                val _ = input.readBytes()
                Uri.parse("content://downloads/1")
            },
            io = pool,
        )
        val downloads = BrowserDownloads(CoroutineScope(Dispatchers.IO), transfer = transfer)
        val id = downloads.start(save)!!
        try {
            assertTrue(reading.await(5, TimeUnit.SECONDS))

            downloads.cancel(id)

            assertTrue("cancelled by the stop itself", call.get()!!.isCanceled())
            downloads.clear()
            assertTrue(downloads.items.value.isEmpty())
        } finally {
            // A failed test must not leave the download running: end the read (made yet or not), free the
            // pool, then stop the download and wait for it, in real time, without hiding the failure.
            ended.set(true)
            call.get()?.cancel()
            pool.release()
            withContext(Dispatchers.IO) { withTimeoutOrNull(5_000) { downloads.clear() } }
        }
    }

    @Test
    fun `nothing is downloaded while the browser is cleared`() = runTest {
        val downloads = BrowserDownloads(this) { _, _ -> error("must not run") }
        BrowserSession.setClearing(true)
        try {
            assertNull(downloads.start(save))
        } finally {
            BrowserSession.setClearing(false)
        }
        advanceUntilIdle()
        assertTrue(downloads.items.value.isEmpty())
    }
}
