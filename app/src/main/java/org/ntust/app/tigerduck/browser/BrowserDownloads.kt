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
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.NonCancellable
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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

/** One file the browser downloaded, or is downloading. */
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
 * The files the browser downloads, the list the ⋮ menu's "Downloaded files"
 * shows: this run's, and under them the saved ones of earlier runs ([saved]).
 * The files themselves go to the phone's Downloads and stay there; [clear],
 * at sign-out, empties the list and stops any download still running.
 */
class BrowserDownloads(
    private val scope: CoroutineScope,
    /** Deletes a saved file; it throws when it could not. */
    private val deleteFile: suspend (Uri) -> Unit = {},
    /** Where the saved files' list is kept for the next run; null keeps none, in a test. */
    private val saved: SavedDownloadList? = null,
    private val transfer: DownloadTransfer,
) {
    private val ids = AtomicLong()
    private val jobs = mutableMapOf<Long, Job>()
    private val state = MutableStateFlow<List<BrowserDownload>>(emptyList())

    /** Newest first. */
    val items: StateFlow<List<BrowserDownload>> = state.asStateFlow()

    /** One write of [saved] at a time, each of the list as it then is, so a late one never brings back what went. */
    private val writing = Mutex()

    /** Reads the earlier runs' files in, under whatever this run has started meanwhile. */
    private val loading: Job? = saved?.let { list ->
        scope.launch {
            val earlier = list.load().map { it.copy(id = ids.incrementAndGet(), showsCard = false) }
            ensureActive()
            state.update { it + earlier }
        }
    }

    /** Returns whether the list was written. */
    private suspend fun write(): Boolean {
        val list = saved ?: return true
        // Before they are read, the earlier files would be written over.
        loading?.join()
        return writing.withLock { list.save(state.value.saved()) }
    }

    /**
     * Ends download [id] as saved at [uri], on the next run's list before it says so: the app may
     * be stopped the moment the student sees it done. To its end once begun, as the file is there.
     */
    private suspend fun finishSaved(id: Long, uri: Uri) = withContext(NonCancellable) {
        loading?.join()
        // Both under the lock, so a download that ends meanwhile writes this one too.
        writing.withLock {
            val _ = saved?.save(state.value.map { if (it.id == id) it.copy(state = BrowserDownload.State.DONE, uri = uri) else it }.saved())
            finish(id, BrowserDownload.State.DONE, uri)
        }
    }

    private fun List<BrowserDownload>.saved() = filter { it.state == BrowserDownload.State.DONE }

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
                finishSaved(id, uri)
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
            val _ = write()
        }
    }

    /**
     * Stops every running download, waits for each to end, and forgets the list. False when the
     * next run could still read the list, which is to be cleared again then.
     */
    suspend fun clear(): Boolean {
        loading?.cancelAndJoin()
        val running = synchronized(jobs) { jobs.values.toList().also { jobs.clear() } }
        running.forEach { it.cancel() }
        running.joinAll()
        state.value = emptyList()
        return write()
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
