package org.ntust.app.tigerduck.network.moodle

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.ntust.app.tigerduck.browser.await
import org.ntust.app.tigerduck.network.MoodleWebserviceError
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * An image a teacher placed in course page text, as its page shows it inline. Only one of the
 * Moodle site's own stored files loads: https on the site's host and port, under
 * `/pluginfile.php/` or `/webservice/pluginfile.php/`, with no dot segment, fetched by the request
 * a file download takes ([MoodleFileUrls.downloadRequest]: the private access key's GET, else the
 * web service's POST with the token in its body). Every redirect hop stays on the site's file paths,
 * a POST follows only a 301, 302 or 303, as a GET, and at most [BYTE_LIMIT] bytes are read, into
 * memory: nothing is written to disk. Any other image stays a link. Ported from iOS
 * `MoodleFileTransfer.inlineImage`.
 */
object MoodleInlineImage {
    const val BYTE_LIMIT = 10 * 1024 * 1024

    /** The longest side an image may have to be decoded at all. */
    const val PIXEL_LIMIT = 4096

    /**
     * [url]'s bytes for the signed-in account. [isCurrent] is asked once the token and the key are
     * in hand, before anything is sent: a renewal can outlast a sign-out, and the next account's
     * token would fetch the image as theirs; it throws [CancellationException] then.
     */
    suspend fun load(webservice: MoodleWebservice, url: String, isCurrent: () -> Boolean): ByteArray {
        if (!MoodleFileUrls.isFileSource(url)) throw MoodleWebserviceError.MalformedResponse("image URL")
        return webservice.withToken { token ->
            val key = webservice.siteInfo(token).privateAccessKey
            if (!isCurrent()) throw CancellationException("signed out before the image was asked for")
            val request = request(url, key, token) ?: throw MoodleWebserviceError.MalformedResponse("image URL")
            fetch(webservice.httpClient(), MoodleFileRedirects.boundTo(request, isCurrent))
        }
    }

    /**
     * The request that fetches [source], or null for one that is not a file source ([MoodleFileUrls.isFileSource])
     * or whose request would still carry a credential in its URL beyond the key's own path.
     */
    fun request(source: String, accessKey: String?, token: String): Request? {
        // The image's own rule, stricter than a download's: no segment decoding to a slash.
        if (!MoodleFileUrls.isFileSource(source)) return null
        val request = MoodleFileUrls.downloadRequest(source, accessKey, token) ?: return null
        // The URL as built, which no normalization may have taken off the site's file paths.
        return request.takeIf { MoodleFileRedirects.isFileHop(it.url) }
    }

    /** [request]'s image, its redirects followed by [MoodleFileRedirects]' rule. Blocking reads run on IO. */
    internal suspend fun fetch(client: OkHttpClient, request: Request): ByteArray {
        val noRedirects = MoodleFileRedirects.client(client)
        var next = request
        repeat(MoodleFileRedirects.MAX_HOPS + 1) {
            val call = noRedirects.newCall(next)
            val response = call.await()
            if (!response.isRedirect) return readImage(call, response)
            next = leftBehind(call, response) { MoodleFileRedirects.next(it, staysOnFiles = true) }
                ?: throw MoodleWebserviceError.MalformedResponse("redirected")
        }
        throw MoodleWebserviceError.MalformedResponse("redirected")
    }

    /**
     * What [read] makes of a redirect [response], from its headers alone. Its call is cancelled, so
     * closing does not drain its body for the connection's reuse, and the close runs on IO, never on
     * the caller's thread.
     */
    internal suspend fun <T> leftBehind(call: Call, response: Response, read: (Response) -> T): T = try {
        read(response)
    } finally {
        call.cancel()
        withContext(NonCancellable + Dispatchers.IO) { response.close() }
    }

    /**
     * [response]'s image, read on IO. Leaving cancels [call] at once, which ends a read stalled on
     * the network; a refused or abandoned read cancels it too, so closing does not drain the rest of
     * the body for the connection's reuse. The response is closed whatever happens, even when the
     * caller has gone before the read starts.
     */
    internal suspend fun readImage(call: Call, response: Response): ByteArray {
        val finished = AtomicBoolean(false)
        try {
            return coroutineScope {
                val cancelsOnLeaving = launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        awaitCancellation()
                    } finally {
                        if (!finished.get()) call.cancel()
                    }
                }
                try {
                    withContext(Dispatchers.IO) { read(response) }.also { finished.set(true) }
                } finally {
                    cancelsOnLeaving.cancel()
                }
            }
        } finally {
            if (!finished.get()) call.cancel()
            response.close()
        }
    }

    /** The body of an image answer, at most [BYTE_LIMIT] bytes. Moodle's own error throws its case. */
    private suspend fun read(response: Response): ByteArray {
        val type = (response.body.contentType()?.toString() ?: response.header("Content-Type"))
            ?.substringBefore(';')?.trim()?.lowercase()
        if (type == "application/json") {
            MoodleWebserviceError.fromJsonBody(response.peekBody(ERROR_REPLY_LIMIT).string())?.let { throw it }
        }
        if (response.body.contentLength() > BYTE_LIMIT) throw MoodleWebserviceError.MalformedResponse("too large")
        if (response.code != 200 || type?.startsWith("image/") != true) {
            throw MoodleWebserviceError.MalformedResponse("not an image")
        }
        val source = response.body.source()
        val out = ByteArrayOutputStream()
        val chunk = ByteArray(64 * 1024)
        while (true) {
            currentCoroutineContext().ensureActive()
            // No more than the allowance left, and one byte past it, which tells a body too long.
            val read = source.read(chunk, 0, minOf(chunk.size, BYTE_LIMIT - out.size() + 1))
            if (read < 0) return out.toByteArray()
            if (out.size() + read > BYTE_LIMIT) throw MoodleWebserviceError.MalformedResponse("too large")
            out.write(chunk, 0, read)
        }
    }

    /** A Moodle error is a few hundred bytes. */
    private const val ERROR_REPLY_LIMIT = 64 * 1024L
}
