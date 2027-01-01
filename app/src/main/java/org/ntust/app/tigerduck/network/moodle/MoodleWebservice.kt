package org.ntust.app.tigerduck.network.moodle

import com.google.gson.JsonElement
import com.google.gson.JsonParser
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.RequestBody.Companion.toRequestBody
import org.ntust.app.tigerduck.auth.failingAfterPost
import org.ntust.app.tigerduck.network.MoodleTokenService
import org.ntust.app.tigerduck.network.MoodleWebserviceError
import org.ntust.app.tigerduck.network.NtustSessionManager
import org.ntust.app.tigerduck.network.UnreadableAnswerException
import org.ntust.app.tigerduck.network.parseRetryAfter
import org.ntust.app.tigerduck.network.retryAfterMs
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.shared.executeCredentialPost
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Every call to Moodle's REST web service goes through here: the request, the error mapping and
 * the token with its renewal, as iOS's `MoodleWebserviceClient` (its issue #260).
 *
 * Moodle sends most errors with a 200 and an `errorcode` body, so the body is read before the
 * status. A 503 with `Retry-After` is the maintenance page an upgrade serves for every request.
 */
@Singleton
class MoodleWebservice internal constructor(
    private val client: () -> OkHttpClient,
    private val tokens: TokenSource,
    /** The school's sign-in now; by default one that never ends, for tests that are not about it. */
    private val currentSignIn: () -> SignIn = SignInSeries().let { series -> { series.current } },
    private val traffic: MoodleTraffic = MoodleTraffic.shared,
) {
    @Inject
    constructor(sessionManager: NtustSessionManager, tokenService: MoodleTokenService) : this(
        client = { sessionManager.client },
        tokens = object : TokenSource {
            override fun stored(): String? = tokenService.currentToken()?.takeIf { it.isNotEmpty() }
            override suspend fun renew(rejected: String?): String = tokenService.renewToken(rejected)
            override fun cameFromPost(token: String) = tokenService.tokenCameFromPost(token)
        },
        currentSignIn = sessionManager::signIn,
    )

    /** Where [withToken] reads and renews the token. Tests pass stand-ins. */
    interface TokenSource {
        fun stored(): String?

        /** A token in place of [rejected], which is null when none was stored. */
        suspend fun renew(rejected: String?): String

        /** Whether [token] came from a renewal that posted the stored password; see [withToken]. */
        fun cameFromPost(token: String): Boolean = false
    }

    /**
     * Runs [body] with the stored token, or a renewed one when none is stored. Once Moodle calls
     * that token invalid, a renewed one replaces it and [body] runs once more. A call that needs
     * the token's user id asks [siteInfo] inside [body], so a stale token there is renewed too.
     *
     * An access error gets one more try with the same token: Moodle answers an expired token with
     * `accessexception` once and deletes it, then answers `invalidtoken`. A function the site does
     * not allow fails the same way twice and starts no renewal.
     *
     * All of it is for one sign-in ([MoodleSignIn]), the caller's or the one now: once that ends, no
     * token is read or renewed for it and none of [body]'s requests goes out. Under
     * [StoredTokenOnly] it is [withStoredToken]'s.
     */
    suspend fun <T> withToken(body: suspend (token: String) -> T): T = forOneSignIn(currentSignIn) { signIn ->
        if (currentCoroutineContext()[StoredTokenOnly] != null) withStoredToken(signIn, body) else traffic.track { withToken(signIn, body) }
    }

    private suspend fun <T> withToken(signIn: SignIn, body: suspend (token: String) -> T): T {
        var renewed: String? = null
        // A renewal that posted the stored password makes this the last attempt, whatever fails
        // after it: asked again, a dead new token would post the password once more (#882).
        return failingAfterPost(posted = { renewed?.let(tokens::cameFromPost) == true }) {
            signIn.orStop()
            val token = tokens.stored() ?: tokens.renew(null).also { renewed = it }
            // Read before the sign-in ended, it is this sign-in's.
            signIn.orStop()
            try {
                try {
                    body(token)
                } catch (_: MoodleWebserviceError.AccessDenied) {
                    body(token)
                }
            } catch (_: MoodleWebserviceError.InvalidToken) {
                signIn.orStop()
                val fresh = tokens.renew(token).also { renewed = it }
                signIn.orStop()
                body(fresh)
            }
        }
    }

    /**
     * Runs [body] for [signIn] with the stored token alone, for what nobody asked to see: with none,
     * or one Moodle refuses, it throws and signs in nowhere, as a renewal may post the password.
     */
    suspend fun <T> withStoredToken(signIn: SignIn, body: suspend (token: String) -> T): T = withContext(MoodleSignIn(signIn)) {
        signIn.orStop()
        val token = tokens.stored() ?: throw MoodleWebserviceError.InvalidToken()
        traffic.trackBehind { body(token) }
    }

    /** [function]'s answer under [token], as JSON. Throws [MoodleWebserviceError] for Moodle's errors. */
    suspend fun call(
        function: String,
        token: String,
        params: List<Pair<String, String>> = emptyList(),
    ): JsonElement = withContext(Dispatchers.IO) {
        signIn().orStop()
        currentCoroutineContext()[StoredTokenOnly]?.orStop(traffic)
        val body = execute(client(), request(function, token, params))
        try {
            JsonParser.parseString(body)
        } catch (e: Exception) {
            throw MoodleWebserviceError.MalformedResponse("$function not JSON: ${e.javaClass.simpleName}")
        }
    }

    /**
     * The bytes [request] downloads, when the reply's type passes [accepts]. A Moodle error,
     * which comes as JSON, throws its own case; a page standing in for the file, such as a
     * sign-in page, throws [MoodleWebserviceError.MalformedResponse]. Redirects go by
     * [MoodleFileRedirects]. Blocking: call on IO.
     */
    suspend fun download(request: Request, accepts: (contentType: String?) -> Boolean): ByteArray =
        MoodleFileRedirects.execute(client(), bound(request)).use { response ->
            // The bare type: Moodle sends its errors as `application/json; charset=utf-8`.
            val type = baseType(response.body.contentType()?.toString() ?: response.header("Content-Type"))
            if (type == "application/json") {
                // No further than an error reply runs: a reply that never ends is not read whole.
                MoodleWebserviceError.fromJsonBody(answeredBody(response) { response.peekBody(ERROR_REPLY_LIMIT).string() })?.let { throw it }
                throw MoodleWebserviceError.MalformedResponse("json in place of a file")
            }
            if (response.code != 200) throw MoodleWebserviceError.HttpStatus(response.code)
            if (!accepts(type)) throw MoodleWebserviceError.MalformedResponse(type.orEmpty())
            response.body.bytes()
        }

    /**
     * Streams [request]'s file into [target], at most [maxBytes] of it. A Moodle error, which comes
     * as JSON whatever its length is said to be, throws its own case, so a dead token starts a
     * renewal; anything other than the file Moodle listed, such as a sign-in page, or more than
     * [maxBytes], throws [MoodleWebserviceError.MalformedResponse]. With no [expectedMime] to check,
     * [refusesPage] refuses a web page in its place. [onProgress] gets the bytes read so far and
     * the length the reply gives, -1 without one. Redirects go by [MoodleFileRedirects]. Cancelling
     * the caller cancels the request, which a blocking read would otherwise sit out.
     */
    suspend fun downloadTo(
        request: Request,
        target: java.io.File,
        expectedMime: String?,
        maxBytes: Long,
        refusesPage: Boolean = false,
        onProgress: (read: Long, length: Long) -> Unit = { _, _ -> },
    ) {
        // The call in flight, which a redirect handled by hand may replace with another.
        val inFlight = AtomicReference<Call?>()
        val bound = bound(request)
        val cancelled = AtomicBoolean(false)
        coroutineScope {
            val cancelOnCancel = launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    cancelled.set(true)
                    inFlight.get()?.cancel()
                }
            }
            try {
                withContext(Dispatchers.IO) {
                    val response = MoodleFileRedirects.execute(client(), bound) { call ->
                        inFlight.set(call)
                        if (cancelled.get()) call.cancel()
                    }
                    readFile(response, target, expectedMime, maxBytes, refusesPage, onProgress)
                }
            } catch (e: Exception) {
                // The request cancelled because its caller was: that is the cancellation, not a
                // network failure to report, nor a status whose body the cancel broke off (#882).
                if (e is java.io.IOException || e.cause is java.io.IOException) currentCoroutineContext().ensureActive()
                throw e
            } finally {
                cancelOnCancel.cancel()
            }
        }
    }

    /** [request] for the sign-in the call is made for, sent on by no redirect once that ends. */
    private suspend fun bound(request: Request): Request = signIn().let { MoodleFileRedirects.boundTo(request) { it.isCurrent } }

    private suspend fun readFile(
        response: Response,
        target: java.io.File,
        expectedMime: String?,
        maxBytes: Long,
        refusesPage: Boolean,
        onProgress: (Long, Long) -> Unit,
    ) {
        response.use {
            val type = response.body.contentType()?.toString() ?: response.header("Content-Type")
            if (baseType(type) == "application/json" || type == null) {
                MoodleWebserviceError.fromJsonBody(answeredBody(response) { response.peekBody(ERROR_REPLY_LIMIT).string() })?.let { throw it }
            }
            checkFile(response.code, type, expectedMime)
            if (refusesPage && expectedMime == null && baseType(type) in PAGE_TYPES) {
                throw MoodleWebserviceError.MalformedResponse(baseType(type).orEmpty())
            }
            val length = response.body.contentLength()
            if (length > maxBytes) throw MoodleWebserviceError.MalformedResponse("larger than listed")
            val source = response.body.source()
            target.outputStream().use { out ->
                val chunk = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = source.read(chunk)
                    if (read < 0) break
                    total += read
                    if (total > maxBytes) throw MoodleWebserviceError.MalformedResponse("larger than listed")
                    out.write(chunk, 0, read)
                    onProgress(total, length)
                }
            }
        }
    }

    /**
     * Uploads [bytes] as [fileName] ([mimeType]) to a new draft area of [token]'s account through
     * Moodle's `webservice/upload.php`, the token in the form, and returns the area's item id, which
     * a function such as `core_user_update_picture` takes. Throws [MoodleWebserviceError] for
     * Moodle's errors, which upload.php answers as the functions do.
     */
    suspend fun uploadDraft(token: String, fileName: String, mimeType: String, bytes: ByteArray): Long =
        withContext(Dispatchers.IO) {
            checkOwned(token)
            signIn().orStop()
            val form = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("token", token)
                .addFormDataPart("filearea", "draft")
                // A new draft area, whose id the answer gives.
                .addFormDataPart("itemid", "0")
                .addFormDataPart("file", fileName, bytes.toRequestBody(mimeType.toMediaType()))
                .build()
            val body = execute(client(), Request.Builder().url(UPLOAD_URL).post(form).build())
            val json = try {
                JsonParser.parseString(body)
            } catch (e: Exception) {
                throw MoodleWebserviceError.MalformedResponse("upload not JSON: ${e.javaClass.simpleName}")
            }
            MoodleJson.draftItemId(json)
        }

    /** The client every request goes through, for a fetch that follows its redirects by hand ([MoodleInlineImage]). */
    internal fun httpClient(): OkHttpClient = client()

    private val siteInfos = MoodleSiteInfos { token -> MoodleJson.siteInfo(call(SITE_INFO_FUNCTION, token)) }

    /**
     * The site info for [token], asked once per token for the sign-in the call is made for; with
     * [sentAfter], from a lookup sent since that [siteInfoMark]. See [MoodleSiteInfos.get].
     */
    suspend fun siteInfo(token: String, sentAfter: Long? = null): MoodleSiteInfo = siteInfos.get(token, signIn(), sentAfter)

    /** This moment, for [siteInfo]'s `sentAfter`. */
    fun siteInfoMark(): Long = siteInfos.mark()

    /** The sign-in the call is made for: [withToken]'s, or the one now. */
    private suspend fun signIn(): SignIn = moodleSignIn() ?: currentSignIn()

    companion object {
        /** On the site in use ([MoodleSite]), read at each request. */
        val WEBSERVICE_URL: String get() = "${MoodleSite.origin}/webservice/rest/server.php"
        val UPLOAD_URL: String get() = "${MoodleSite.origin}/webservice/upload.php"
        const val SITE_INFO_FUNCTION = "core_webservice_get_site_info"

        /**
         * The web-service URL for [function]. The token and the parameters go in the form body,
         * never here: a URL ends up in access logs, and the token is the account's Moodle access.
         * Moodle's REST server reads `wstoken` from the body as from the query.
         */
        fun url(function: String): String = "$WEBSERVICE_URL?moodlewsrestformat=json&wsfunction=$function"

        /**
         * [function]'s request under [token]: the token first in the form, then [params]. A token of
         * another site than the one in use throws [MoodleWebserviceError.InvalidToken] ([MoodleSite.ownsToken]).
         */
        internal fun request(function: String, token: String, params: List<Pair<String, String>>): Request {
            checkOwned(token)
            val form = FormBody.Builder()
                .add("wstoken", token)
                .apply { params.forEach { (k, v) -> add(k, v) } }
                .build()
            return Request.Builder().url(url(function)).post(form).build()
        }

        /** A token not a local site's own, which only a debug build has, goes as no token ([MoodleSite.ownsToken]). */
        internal fun checkOwned(token: String) {
            if (!MoodleSite.ownsToken(token)) throw MoodleWebserviceError.InvalidToken()
        }

        /**
         * Runs [request] through [client] and returns the body of an answer, or throws: Moodle's
         * own error from the body whatever the status, [MoodleWebserviceError.SiteMaintenance]
         * for the maintenance page, [MoodleWebserviceError.HttpStatus] for any other failure.
         * A request that never got an answer throws its `IOException`.
         */
        fun execute(client: OkHttpClient, request: Request): String =
            send(client, request).use { response ->
                // Maintenance is said by the status and header, ahead of a body that may stall (#882).
                if (response.code == 503 && response.header("Retry-After") != null) throw MoodleWebserviceError.SiteMaintenance()
                val body = answeredBody(response) { response.body.string() }
                checkAnswer(response.code, response.header("Retry-After"), body)
                body
            }

        /**
         * [request]'s answer through [client]. A POST carries a token in its body, so it goes by
         * [executeCredentialPost]: a 307 or a 308 would make OkHttp send the same body again to
         * wherever the redirect points, and that body stays with the Moodle site. A redirect the
         * POST may not follow throws [MoodleWebserviceError.MalformedResponse]. The caller closes the
         * response.
         */
        private fun send(client: OkHttpClient, request: Request): Response {
            if (request.method != "POST") return client.newCall(request).execute()
            // A dropped connection is still tried again, as it was before: these calls name no
            // password and count toward no lockout.
            return client.executeCredentialPost(request, retryOnConnectionFailure = true)
                ?: throw MoodleWebserviceError.MalformedResponse("redirected")
        }

        /** What a sign-in or error page is served as. */
        private val PAGE_TYPES = setOf("text/html", "application/xhtml+xml")

        /** A Moodle error is a few hundred bytes, so a longer JSON reply is the file itself. */
        private const val ERROR_REPLY_LIMIT = 64 * 1024L

        /** `"Application/PDF; name=a.pdf"` -> `"application/pdf"`. */
        private fun baseType(raw: String?): String? =
            raw?.substringBefore(';')?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }

        /**
         * Moodle serves a stored file with the MIME type it lists for it, so another type is a
         * page standing in for the file.
         */
        internal fun checkFile(code: Int, contentType: String?, expectedMime: String?) {
            if (code != 200) throw MoodleWebserviceError.HttpStatus(code)
            val expected = baseType(expectedMime) ?: return
            val served = baseType(contentType)
            if (served != expected) throw MoodleWebserviceError.MalformedResponse(served.orEmpty())
        }

        /**
         * [response]'s body as [read] reads it, or, for a 4xx whose body breaks off, its status:
         * Moodle's answer whatever its body does, never a dropped connection to retry (#882).
         */
        internal inline fun <T> answeredBody(response: Response, read: () -> T): T = try {
            read()
        } catch (e: IOException) {
            if (response.code in 400..499) throw MoodleWebserviceError.HttpStatus(response.code, response.retryAfterMs()).apply { initCause(e) }
            throw e
        }

        internal fun checkAnswer(code: Int, retryAfter: String?, body: String) {
            MoodleWebserviceError.fromJsonBody(body)?.let { error ->
                // An error with no case of its own in a 5xx is the server's: maintenance, or a
                // status retried as one (#882).
                if (error !is MoodleWebserviceError.MalformedResponse || code !in 500..599) throw error
            }
            if (code == 503 && retryAfter != null) throw MoodleWebserviceError.SiteMaintenance()
            if (code !in 200..299) {
                throw MoodleWebserviceError.HttpStatus(code, parseRetryAfter(retryAfter, System.currentTimeMillis()))
            }
            // A page where the JSON should be: a captive portal's, a proxy's (#928).
            if (body.trimStart().startsWith("<")) throw UnreadableAnswerException("Moodle answered a page")
        }
    }
}
