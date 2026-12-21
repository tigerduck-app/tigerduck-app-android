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
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.ntust.app.tigerduck.browser.await
import org.ntust.app.tigerduck.network.MoodleWebserviceError
import org.ntust.app.tigerduck.shared.tls.pinHostName
import java.io.ByteArrayOutputStream
import java.io.InterruptedIOException
import java.net.URI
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
        if (!isFileSource(url)) throw MoodleWebserviceError.MalformedResponse("image URL")
        return webservice.withToken { token ->
            val key = webservice.siteInfo(token).privateAccessKey
            if (!isCurrent()) throw CancellationException("signed out before the image was asked for")
            val request = request(url, key, token) ?: throw MoodleWebserviceError.MalformedResponse("image URL")
            fetch(webservice.httpClient(), request.newBuilder().tag(SignedIn::class.java, SignedIn(isCurrent)).build(), listOfNotNull(token, key))
        }
    }

    /**
     * The sign-in a request's credentials are of, which every call of its fetch, each redirect hop
     * included, asks again as it runs: a call that waited in OkHttp's queue past a sign-out goes out
     * under no one.
     */
    class SignedIn(val isCurrent: () -> Boolean)

    private val refusesStale = Interceptor { chain ->
        if (chain.request().tag(SignedIn::class.java)?.isCurrent?.invoke() == false) {
            throw InterruptedIOException("the account this image was asked for has signed out")
        }
        chain.proceed(chain.request())
    }

    /**
     * The request that fetches [source], or null for one that is not a file source ([isFileSource])
     * or whose request would still carry a credential in its URL beyond the key's own path.
     */
    fun request(source: String, accessKey: String?, token: String): Request? {
        if (!isFileSource(source)) return null
        val request = MoodleFileUrls.downloadRequest(source, accessKey, token) ?: return null
        // The URL as built, which no normalization may have taken off the site's file paths.
        return request.takeIf { isUnder(it.url.toString(), FILE_HOPS) && !carriesCredential(it.url) }
    }

    /** A stored file of the site, which [request] can fetch. */
    fun isFileSource(raw: String): Boolean = isUnder(raw, FILE_SOURCES)

    /**
     * HTTPS on the site's host, in any case but written with no trailing dot, which is another name
     * to TLS and cookies, and on its port, with no user information.
     */
    fun isSiteOrigin(url: HttpUrl): Boolean = url.isHttps && url.username.isEmpty() && url.password.isEmpty() &&
        !url.host.endsWith('.') && pinHostName(url.host) == pinHostName(MoodleSite.host) && url.port == MoodleSite.port

    /**
     * Whether [raw], as written, has a path the server, or OkHttp as it parses, could read as
     * another: a `.` or `..` segment, decoded once or twice and before any `;` parameter, a segment
     * that decodes to a slash, or a backslash, raw or percent-encoded. One that does not parse counts.
     */
    fun hasUnsafePath(raw: String): Boolean {
        if ('\\' in raw) return true
        val path = runCatching { URI(raw).rawPath }.getOrNull() ?: return true
        return path.split('/').any { segment ->
            val once = MoodleCredentialScrub.lenientPercentDecoded(segment)
            listOf(once, MoodleCredentialScrub.lenientPercentDecoded(once)).any { name ->
                '/' in name || '\\' in name || name.substringBefore(';') in DOT_SEGMENTS
            }
        }
    }

    private fun isUnder(raw: String, paths: List<String>): Boolean {
        val url = raw.toHttpUrlOrNull() ?: return false
        return isSiteOrigin(url) && !hasUnsafePath(raw) && !hasTrailingDotHost(raw) && paths.any { url.encodedPath.startsWith(it) }
    }

    /** Whether [raw]'s host, as written, ends in a dot, which OkHttp may not keep. */
    private fun hasTrailingDotHost(raw: String): Boolean =
        runCatching { URI(raw).rawAuthority }.getOrNull()?.substringAfterLast('@')?.substringBefore(':')?.endsWith('.') == true

    /**
     * Whether [url] holds one of [secrets], the token or the key, anywhere, written any way
     * ([MoodlePageTexts.holdsAny]), but for a key in its own place, `/tokenpluginfile.php/<key>/`.
     */
    private fun holdsSecret(url: HttpUrl, secrets: List<String>): Boolean {
        val rest = if (url.pathSegments.firstOrNull() == "tokenpluginfile.php") url.newBuilder().removePathSegment(1).build() else url
        return MoodlePageTexts.holdsAny(rest.toString(), secrets)
    }

    /** Whether [url] carries a Moodle credential: a `token` or `wstoken` item in any case, or a `/wstoken/` segment. */
    private fun carriesCredential(url: HttpUrl): Boolean =
        url.queryParameterNames.any { it.lowercase() in CREDENTIAL_ITEMS } || url.pathSegments.any { it.lowercase() == "wstoken" }

    /** [request]'s image, its redirects followed by hand; see the class. Blocking reads run on IO. */
    internal suspend fun fetch(client: OkHttpClient, request: Request, secrets: List<String> = emptyList()): ByteArray {
        val noRedirects = client.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            // First, as the call runs, and again just before each request goes out.
            .apply { interceptors().add(0, refusesStale) }
            .addNetworkInterceptor(refusesStale)
            .build()
        val posts = request.method == "POST"
        var next = request
        repeat(MAX_HOPS + 1) {
            val call = noRedirects.newCall(next)
            val response = call.await()
            if (!response.isRedirect) return readImage(call, response)
            next = leftBehind(call, response) { followed(it, posts, secrets) } ?: throw MoodleWebserviceError.MalformedResponse("redirected")
        }
        throw MoodleWebserviceError.MalformedResponse("redirected")
    }

    /**
     * The request [response]'s redirect is followed with, or null where it may not go: off the site's
     * file paths (a POST's never to the private access key's), with a credential or user information
     * in it, or a 307 or 308, which resends the body, of a POST that carries the token.
     */
    private fun followed(response: Response, posts: Boolean, secrets: List<String>): Request? {
        val location = response.header("Location") ?: return null
        if (hasUnsafePath(location) || hasTrailingDotHost(location)) return null
        val target = response.request.url.resolve(location) ?: return null
        if (!isUnder(target.toString(), if (posts) FILE_SOURCES else FILE_HOPS) || carriesCredential(target)) return null
        if (holdsSecret(target, secrets)) return null
        return when {
            response.code in FOLLOWED_AS_GET -> response.request.newBuilder().url(target).get().build()
            !posts && response.code in KEEPS_METHOD -> response.request.newBuilder().url(target).build()
            else -> null
        }
    }

    /**
     * What [read] makes of a redirect [response], from its headers alone. Its call is cancelled, so
     * closing does not drain its body for the connection's reuse, and the close runs on IO, never on
     * the caller's thread.
     */
    private suspend fun <T> leftBehind(call: Call, response: Response, read: (Response) -> T): T = try {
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

    private val FILE_SOURCES = listOf("/pluginfile.php/", "/webservice/pluginfile.php/")
    private val FILE_HOPS = FILE_SOURCES + "/tokenpluginfile.php/"

    private val DOT_SEGMENTS = setOf(".", "..")
    private val CREDENTIAL_ITEMS = setOf("token", "wstoken")
    private val FOLLOWED_AS_GET = setOf(301, 302, 303)
    private val KEEPS_METHOD = setOf(307, 308)

    /** Hops a fetch follows at most before it counts as a loop. */
    private const val MAX_HOPS = 5

    /** A Moodle error is a few hundred bytes. */
    private const val ERROR_REPLY_LIMIT = 64 * 1024L
}
