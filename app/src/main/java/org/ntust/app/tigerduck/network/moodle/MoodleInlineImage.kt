package org.ntust.app.tigerduck.network.moodle

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.ntust.app.tigerduck.browser.await
import org.ntust.app.tigerduck.network.MoodleWebserviceError
import org.ntust.app.tigerduck.shared.tls.pinHostName
import java.io.ByteArrayOutputStream
import java.net.URI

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
            fetch(webservice.httpClient(), request)
        }
    }

    /** The request that fetches [source], or null for one that is not a file source ([isFileSource]). */
    fun request(source: String, accessKey: String?, token: String): Request? =
        if (isFileSource(source)) MoodleFileUrls.downloadRequest(source, accessKey, token) else null

    /** A stored file of the site, which [request] can fetch. */
    fun isFileSource(raw: String): Boolean = isUnder(raw, FILE_SOURCES)

    /** HTTPS on the site's host, in any case and a trailing dot aside, and on its port. */
    fun isSiteOrigin(url: HttpUrl): Boolean =
        url.isHttps && pinHostName(url.host) == pinHostName(MoodleSite.host) && url.port == MoodleSite.port

    /**
     * Whether [raw], as written, has a `.` or `..` segment, percent-decoded, which the server (and
     * OkHttp, as it parses) would resolve out of the file path. One that does not parse counts.
     */
    fun hasDotSegment(raw: String): Boolean {
        val path = runCatching { URI(raw).rawPath }.getOrNull() ?: return true
        return path.split('/').any { MoodleCredentialScrub.lenientPercentDecoded(it).let { name -> name == "." || name == ".." } }
    }

    private fun isUnder(raw: String, paths: List<String>): Boolean {
        val url = raw.toHttpUrlOrNull() ?: return false
        return isSiteOrigin(url) && !hasDotSegment(raw) && paths.any { url.encodedPath.startsWith(it) }
    }

    /** [request]'s image, its redirects followed by hand; see the class. Blocking reads run on IO. */
    internal suspend fun fetch(client: OkHttpClient, request: Request): ByteArray {
        val noRedirects = client.newBuilder().followRedirects(false).followSslRedirects(false).build()
        val posts = request.method == "POST"
        var next = request
        repeat(MAX_HOPS + 1) {
            val response = noRedirects.newCall(next).await()
            if (!response.isRedirect) return withContext(Dispatchers.IO) { response.use { read(it) } }
            next = response.use { followed(it, posts) } ?: throw MoodleWebserviceError.MalformedResponse("redirected")
        }
        throw MoodleWebserviceError.MalformedResponse("redirected")
    }

    /**
     * The request [response]'s redirect is followed with, or null where it may not go: off the site's
     * file paths, or a 307 or 308, which resends the body, of a POST that carries the token.
     */
    private fun followed(response: Response, posts: Boolean): Request? {
        val location = response.header("Location") ?: return null
        if (hasDotSegment(location)) return null
        val target = response.request.url.resolve(location) ?: return null
        if (!isUnder(target.toString(), FILE_HOPS)) return null
        return when {
            response.code in FOLLOWED_AS_GET -> response.request.newBuilder().url(target).get().build()
            !posts && response.code in KEEPS_METHOD -> response.request.newBuilder().url(target).build()
            else -> null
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
            val read = source.read(chunk)
            if (read < 0) return out.toByteArray()
            if (out.size() + read > BYTE_LIMIT) throw MoodleWebserviceError.MalformedResponse("too large")
            out.write(chunk, 0, read)
        }
    }

    private val FILE_SOURCES = listOf("/pluginfile.php/", "/webservice/pluginfile.php/")
    private val FILE_HOPS = FILE_SOURCES + "/tokenpluginfile.php/"

    private val FOLLOWED_AS_GET = setOf(301, 302, 303)
    private val KEEPS_METHOD = setOf(307, 308)

    /** Hops a fetch follows at most before it counts as a loop. */
    private const val MAX_HOPS = 5

    /** A Moodle error is a few hundred bytes. */
    private const val ERROR_REPLY_LIMIT = 64 * 1024L
}
