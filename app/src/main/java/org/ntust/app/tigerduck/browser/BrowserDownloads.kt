package org.ntust.app.tigerduck.browser

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resumeWithException
import org.ntust.app.tigerduck.shared.tls.PinnedTls
import org.ntust.app.tigerduck.shared.tls.pinnedClientBuilder

/** What the browser does with a file a page offers. */
sealed interface DownloadPlan {
    /**
     * Saves it to the phone's Downloads as [fileName]. [anyPage]: asked for in a browser the
     * caller left unrestricted, whose every hop may go anywhere. [restriction] follows the launch
     * through redirects, including its first host and any SSO hosts added at opening. Without
     * [withCookies], asked for in a browser opened at risk, it carries none of the browser's cookies
     * and keeps none. With [cookies], asked for in the links browser, it carries and keeps that
     * profile's alone, never the app's own.
     */
    data class Save(
        val url: String,
        val fileName: String,
        val mimeType: String,
        val anyPage: Boolean = false,
        val restriction: BrowserAllowlist? = null,
        val withCookies: Boolean = true,
        val cookies: DownloadCookies? = null,
    ) : DownloadPlan

    /** Not saved: off the allowlist, or not an https file the browser can fetch again (`blob:`, `data:`). */
    data object Refused : DownloadPlan

    /**
     * Not saved, and nothing said: an empty answer with neither a type nor a name, which is no file.
     * A site's sign-in route answers so once signed in, as course evaluation's `Home/Login` does.
     */
    data object Empty : DownloadPlan
}

/** A WebView profile's cookies, as a download carries and keeps them; the links browser's ([DownloadPlan.Save.cookies]). */
interface DownloadCookies {
    /** The cookies [url] is sent, as `CookieManager.getCookie` gives them. */
    fun cookieFor(url: String): String?

    /** Keeps a redirect's Set-Cookie value for the address that sent it, done before it returns. */
    fun keep(url: String, setCookie: String)
}

object BrowserDownloadPlans {
    private const val GENERIC_TYPE = "application/octet-stream"

    /**
     * Unicode's direction marks and overrides: in a name, `invoice` + U+202E + `fdp.apk` reads
     * `invoicekpa.pdf`.
     */
    private val DIRECTION_MARKS = setOf('\u061C', '\u200E', '\u200F', '\u202A', '\u202B', '\u202C', '\u202D', '\u202E', '\u2066', '\u2067', '\u2068', '\u2069')

    /**
     * The plan for a download of [url]: only an https file on a site the
     * allowlist lets in is saved, under the name [guessFileName] makes of it
     * (`URLUtil.guessFileName`), with no direction marks, so it reads as it
     * is where the browser asks and in Downloads, and the type the server
     * gave, or the name's. An answer the WebView says is empty
     * ([contentLength] 0, -1 when it does not know) with neither a type nor a
     * name is none ([DownloadPlan.Empty]).
     */
    fun plan(
        url: String,
        contentDisposition: String?,
        mimeType: String?,
        contentLength: Long = -1,
        allowlist: BrowserAllowlist,
        guessFileName: (url: String, contentDisposition: String?, mimeType: String?) -> String,
        mimeOfExtension: (String) -> String?,
    ): DownloadPlan {
        if (!allowlist.allows(url)) return DownloadPlan.Refused
        val given = mimeType?.substringBefore(';')?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it != GENERIC_TYPE }
        if (contentLength == 0L && given == null && contentDisposition.isNullOrBlank()) return DownloadPlan.Empty
        val name = guessFileName(url, contentDisposition, given).filterNot { it in DIRECTION_MARKS }.trim().ifEmpty { "download" }
        val type = given ?: name.substringAfterLast('.', "").takeIf { it.isNotEmpty() }?.let { mimeOfExtension(it.lowercase()) } ?: GENERIC_TYPE
        return DownloadPlan.Save(url, name, type, anyPage = allowlist.anyPage, restriction = allowlist)
    }
}

/** One file the browser downloaded, or is downloading, this session. */
data class BrowserDownload(
    val id: Long,
    val fileName: String,
    val mimeType: String,
    val bytes: Long = 0,
    /** Null while the size is not known. */
    val total: Long? = null,
    val state: State = State.RUNNING,
    /** The saved file, once [State.DONE]. */
    val uri: Uri? = null,
    /** Whether its card is over the page: while it runs, and then as the last to finish, until closed. */
    val showsCard: Boolean = true,
) {
    enum class State { RUNNING, DONE, FAILED, CANCELLED }
}

/** Fetches a file and saves it where the student can find it. */
fun interface DownloadTransfer {
    /** Saves [plan]'s file, reporting bytes as they come, and gives the saved file back. */
    suspend fun download(plan: DownloadPlan.Save, progress: (bytes: Long, total: Long?) -> Unit): Uri
}

/**
 * The files the browser downloads, in memory for this run of the app: the
 * list the ⋮ menu's "Downloaded files" shows. The files themselves go to the
 * phone's Downloads and stay there; [clear], at sign-out, empties the list
 * and stops any download still running.
 */
class BrowserDownloads(
    private val scope: CoroutineScope,
    /** Deletes a saved file; it throws when it could not. */
    private val deleteFile: suspend (Uri) -> Unit = {},
    private val transfer: DownloadTransfer,
) {
    private val ids = AtomicLong()
    private val jobs = mutableMapOf<Long, Job>()
    private val state = MutableStateFlow<List<BrowserDownload>>(emptyList())

    /** Newest first. */
    val items: StateFlow<List<BrowserDownload>> = state.asStateFlow()

    /**
     * Starts saving [plan]'s file, for a page of browser [session]; null,
     * saving nothing, while the browser is cleared ([BrowserSession.clearing])
     * or for a page from before a clearing: the departing student's, not yet
     * closed, may still ask. The download is registered before it runs, so a
     * clearing stops it whenever it began.
     */
    fun start(plan: DownloadPlan.Save, session: Int = BrowserSession.generation.value): Long? = synchronized(jobs) {
        if (BrowserSession.clearing.value || session != BrowserSession.generation.value) return null
        val id = ids.incrementAndGet()
        state.update { listOf(BrowserDownload(id, plan.fileName, plan.mimeType)) + it }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val uri = transfer.download(plan) { bytes, total ->
                    change(id) { if (it.state == BrowserDownload.State.RUNNING) it.copy(bytes = bytes, total = total) else it }
                }
                finish(id, BrowserDownload.State.DONE, uri)
            } catch (e: CancellationException) {
                finish(id, BrowserDownload.State.CANCELLED)
                throw e
            } catch (_: Exception) {
                finish(id, BrowserDownload.State.FAILED)
            } finally {
                synchronized(jobs) { jobs.remove(id) }
            }
        }
        jobs[id] = job
        job.start()
        id
    }

    fun cancel(id: Long) {
        // Registered until it has stopped, which its finally says: a clearing waits for it till then.
        synchronized(jobs) { jobs[id] }?.cancel()
        finish(id, BrowserDownload.State.CANCELLED)
    }

    /** Takes download [id]'s card away for the rest of the run, as the student closed it or opened the file. */
    fun closeCard(id: Long) = change(id) { it.copy(showsCard = false) }

    /** Takes every finished download's card away, as the browser closes, so the next page opens without one. */
    fun closeFinishedCards() =
        state.update { list -> list.map { it.copy(showsCard = it.state == BrowserDownload.State.RUNNING) } }

    /** Deletes a finished download's file, and then its row; the row stays when the file could not be. */
    fun delete(id: Long) {
        val uri = state.value.firstOrNull { it.id == id }?.uri ?: return
        scope.launch {
            try {
                deleteFile(uri)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return@launch
            }
            state.update { list -> list.filterNot { it.id == id } }
        }
    }

    /** Stops every running download, waits for each to end, and forgets the list. */
    suspend fun clear() {
        val running = synchronized(jobs) { jobs.values.toList().also { jobs.clear() } }
        running.forEach { it.cancel() }
        running.joinAll()
        state.value = emptyList()
    }

    /**
     * Ends download [id] as [end], its card now the only one a finished download shows. One that
     * ended already stays as it is, but for a file saved just as it was cancelled.
     */
    private fun finish(id: Long, end: BrowserDownload.State, uri: Uri? = null) = state.update { list ->
        val ran = list.any { it.id == id && it.state == BrowserDownload.State.RUNNING }
        if (!ran && end != BrowserDownload.State.DONE) return@update list
        list.map {
            when {
                it.id == id -> it.copy(state = end, uri = uri)
                ran && it.state != BrowserDownload.State.RUNNING -> it.copy(showsCard = false)
                else -> it
            }
        }
    }

    private fun change(id: Long, edit: (BrowserDownload) -> BrowserDownload) {
        state.update { list -> list.map { if (it.id == id) edit(it) else it } }
    }
}

/**
 * Fetches with a client of its own, which holds no cookies of the app's: each
 * request carries the browser's cookies for its own host ([cookieFor],
 * `CookieManager.getCookie`) and the browser's user agent. A redirect's
 * cookies go into the browser's ([keepCookie], `CookieManager.setCookie`)
 * before the next hop, as the browser keeps them when it follows a redirect
 * itself, so the WebView's own host, path and expiry rules decide what the
 * next hop sends. They cannot outlive a sign-out's clearing: each is set,
 * and done, inside the download, which the clearing stops and waits for
 * before it removes the browser's cookies. Nor one that leaves the download
 * running (Settings' website data): a cookie is kept only while the session
 * the download began in goes on, and then no more. A plan without the
 * browser's cookies ([DownloadPlan.Save.withCookies]) sends and keeps none;
 * one with a profile's own ([DownloadPlan.Save.cookies]) sends and keeps those.
 * Redirects are followed here, one at a time, so a cookie never goes to a
 * host it is not for and a redirect off the allowlist stops the download.
 * The file is written to MediaStore's Downloads, pending until complete and
 * deleted when the download fails or is stopped.
 */
class MediaStoreDownloadTransfer(
    private val context: Context,
    private val allowlist: () -> BrowserAllowlist,
    private val cookieFor: (String) -> String?,
    /** Keeps a redirect's Set-Cookie value for the address that sent it, done before it returns. */
    private val keepCookie: (url: String, setCookie: String) -> Unit,
    private val userAgent: () -> String?,
    /** [client]'s, pinned, in the app; a test's own. */
    private val client: OkHttpClient,
    /** Where the body goes; MediaStore's Downloads, a stand-in in tests. */
    private val save: (suspend (DownloadPlan.Save, Long?, java.io.InputStream, (Long, Long?) -> Unit) -> Uri)? = null,
    /** Where the fetch runs; Dispatchers.IO, a test's own. */
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : DownloadTransfer {

    override suspend fun download(plan: DownloadPlan.Save, progress: (Long, Long?) -> Unit): Uri = withContext(io) {
        val session = BrowserSession.generation.value
        val cookieOf = plan.cookies?.let { it::cookieFor } ?: cookieFor
        val keep = plan.cookies?.let { it::keep } ?: keepCookie
        var url = plan.url
        repeat(MAX_REDIRECTS + 1) {
            // A download stopped at a sign-out asks for nothing more, under anyone's cookies.
            currentCoroutineContext().ensureActive()
            val hopAllowlist = plan.restriction ?: allowlist().let { if (plan.anyPage) it.lettingAnyPageIn() else it }
            if (!hopAllowlist.allows(url)) throw IOException("download left the allowlist")
            // It carries the browser's cookies, SSO's session among them, which a logout would end.
            if (BrowserRouting.isRefusedLogout(url, hopAllowlist)) throw IOException("download reached a logout")
            val request = Request.Builder().url(url).apply {
                if (plan.withCookies) cookieOf(url)?.takeIf { it.isNotBlank() }?.let { header("Cookie", it) }
                userAgent()?.let { header("User-Agent", it) }
            }.build()
            when (val hop = hop(client.newCall(request), plan, progress)) {
                is Hop.Redirect -> {
                    for (cookie in hop.cookies.takeIf { plan.withCookies }.orEmpty()) {
                        // Stopped by a clearing meanwhile: nothing more goes into the browser's cookies.
                        currentCoroutineContext().ensureActive()
                        // Nor after one that let it run: the cookies it cleared stay gone.
                        BrowserSession.ifStill(session) { keep(url, cookie) }
                    }
                    url = hop.url
                }
                is Hop.Saved -> return@withContext hop.uri
            }
        }
        throw IOException("too many redirects")
    }

    private sealed interface Hop {
        /** On to [url], with the redirect's Set-Cookie values. */
        data class Redirect(val url: String, val cookies: List<String>) : Hop
        data class Saved(val uri: Uri) : Hop
    }

    /**
     * One request: a redirect to follow, or the file saved. The call is stopped with the
     * download however far it got, its body's read included, which blocks until the call is.
     * The stop cancels it itself, in the thread that stops the download: [stop], a job with
     * nothing to run, ends the moment its parent is cancelled, so no other coroutine has to
     * get a worker first, or start at all.
     */
    private suspend fun hop(call: Call, plan: DownloadPlan.Save, progress: (Long, Long?) -> Unit): Hop {
        val stop = Job(currentCoroutineContext().job)
        stop.invokeOnCompletion { cause -> if (cause != null) call.cancel() }
        try {
            call.await().use { response ->
                if (response.isRedirect) {
                    val next = response.header("Location")?.let { response.request.url.resolve(it)?.toString() }
                        ?: throw IOException("redirect without a location")
                    return Hop.Redirect(next, response.headers("Set-Cookie"))
                }
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                val body = response.body
                val total = body.contentLength().takeIf { it >= 0 }
                return Hop.Saved((save ?: ::saveToDownloads)(plan, total, body.byteStream(), progress))
            }
        } finally {
            stop.complete()
        }
    }

    private suspend fun saveToDownloads(plan: DownloadPlan.Save, total: Long?, input: java.io.InputStream, progress: (Long, Long?) -> Unit): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, plan.fileName)
            put(MediaStore.Downloads.MIME_TYPE, plan.mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IOException("no Downloads entry")
        try {
            resolver.openOutputStream(uri)?.use { out ->
                val buffer = ByteArray(64 * 1024)
                var bytes = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                    bytes += read
                    progress(bytes, total)
                }
            } ?: throw IOException("Downloads entry not writable")
            currentCoroutineContext().ensureActive()
            resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            return uri
        } catch (e: Throwable) {
            val _ = runCatching { resolver.delete(uri, null, null) }
            throw e
        }
    }

    companion object {
        private const val MAX_REDIRECTS = 10

        /**
         * The download client: the app's pinned trust, as every client's (TLS pins spec, A9),
         * though the browser's own WebView isn't pinned; redirects are followed by hand.
         */
        fun client(tls: PinnedTls): OkHttpClient = pinnedClientBuilder(tls)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }
}

/** The call, stopped when the coroutine waiting on it is: a blocking execute() would run on. */
internal suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onResponse(call: Call, response: Response) {
            cont.resume(response) { _, _, _ -> response.close() }
        }

        override fun onFailure(call: Call, e: IOException) {
            if (cont.isActive) cont.resumeWithException(e)
        }
    })
}
