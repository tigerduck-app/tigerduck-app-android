package org.ntust.app.tigerduck.network.moodle

import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.ntust.app.tigerduck.network.MoodleWebserviceError
import java.io.InterruptedIOException

/**
 * The one redirect rule of every Moodle file request, an attachment's, a member picture's and an
 * inline image's: no hop after the sign-in ends, none off HTTPS, none that holds a private access
 * key other than the request's own on the site's own file script, and none that brings the site a
 * credential. An inline image also stays on the site's file paths. A POST, which carries the
 * token, follows only a 301, 302 or 303, as a GET without its body. Ported from iOS
 * `MoodleFileRedirects`.
 */
internal object MoodleFileRedirects {

    /**
     * What a file request was made with, its tag from [MoodleFileUrls.downloadRequest] on, for every
     * hop to be checked against. No `toString` of its own: a request's prints its tags.
     */
    class Credentials(val token: String, key: String?) {
        val key: String? = key?.takeIf { it.isNotEmpty() }
    }

    /**
     * The sign-in a request's credentials are of, which every call of its fetch, each redirect hop
     * included, asks again as it runs: a call that waited in OkHttp's queue past a sign-out goes out
     * under no one.
     */
    class SignedIn(val isCurrent: () -> Boolean)

    /** Hops a fetch follows at most before it counts as a loop. */
    const val MAX_HOPS = 5

    private const val KEYED_SCRIPT = "tokenpluginfile.php"
    private val FILE_HOPS = MoodleFileUrls.FILE_SOURCES + "/$KEYED_SCRIPT/"
    private val CREDENTIAL_ITEMS = setOf("token", "wstoken")
    private val FOLLOWED_AS_GET = setOf(301, 302, 303)
    private val KEEPS_METHOD = setOf(307, 308)

    private val refusesStale = Interceptor { chain ->
        if (!isCurrent(chain.request())) throw InterruptedIOException("the account this file was asked for has signed out")
        chain.proceed(chain.request())
    }

    private fun isCurrent(request: Request): Boolean = request.tag(SignedIn::class.java)?.isCurrent?.invoke() != false

    /** [base] following no redirect itself and sending nothing of a request whose sign-in ([SignedIn]) has ended. */
    fun client(base: OkHttpClient): OkHttpClient = base.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        // First, as the call runs, and again just before each request goes out.
        .apply { interceptors().add(0, refusesStale) }
        .addNetworkInterceptor(refusesStale)
        .build()

    /** [request] sent only while [isCurrent], its redirect hops too. */
    fun boundTo(request: Request, isCurrent: () -> Boolean): Request =
        request.newBuilder().tag(SignedIn::class.java, SignedIn(isCurrent)).build()

    /**
     * [request]'s answer, its redirects followed by [next]; blocking. [onCall] gets each call before
     * it runs. A redirect that may not be followed throws. The caller closes the response.
     */
    fun execute(base: OkHttpClient, request: Request, onCall: (Call) -> Unit = {}): Response {
        val client = client(base)
        var sending = request
        repeat(MAX_HOPS + 1) {
            val call = client.newCall(sending).also(onCall)
            val response = call.execute()
            if (!response.isRedirect) return response
            // From the headers alone: a cancelled call's body is not drained as it closes.
            val hop = next(response, staysOnFiles = false)
            call.cancel()
            response.close()
            sending = hop ?: throw MoodleWebserviceError.MalformedResponse("redirected")
        }
        throw MoodleWebserviceError.MalformedResponse("redirected")
    }

    /**
     * The request [response]'s redirect is followed with, or null where it may not go; see the
     * class. With [staysOnFiles], only to the site's file paths.
     */
    fun next(response: Response, staysOnFiles: Boolean): Request? {
        val sent = response.request
        val location = response.header("Location") ?: return null
        val target = sent.url.resolve(location) ?: return null
        val credentials = sent.tag(Credentials::class.java)
        if (!isCurrent(sent) || !target.isHttps || holdsStrayKey(target, credentials)) return null
        if (staysOnFiles) {
            if (MoodleFileUrls.hasUnsafePath(location) || MoodleFileUrls.hasTrailingDotHost(location)) return null
            if (!isFileHop(target)) return null
        } else if (MoodleFileUrls.isSiteHost(target.host) && carriesCredential(target)) {
            return null
        }
        // A fetch that began as the token's POST keeps to the POST's rule on every hop.
        val posts = sent.method == "POST" || credentials != null && credentials.key == null
        return when {
            response.code in FOLLOWED_AS_GET -> sent.newBuilder().url(target).get().build()
            !posts && response.code in KEEPS_METHOD -> sent.newBuilder().url(target).build()
            else -> null
        }
    }

    /** Whether [url] is one of the site's stored files and carries no credential but a key in its own place. */
    fun isFileHop(url: HttpUrl): Boolean = MoodleFileUrls.isUnder(url.toString(), FILE_HOPS) && !carriesCredential(url)

    /**
     * Whether [url] holds a private access key, or the request's token, anywhere, written any way
     * ([MoodlePageTexts.holdsAny]), but for the request's own key on the site's own file script,
     * `/tokenpluginfile.php/<key>/`. That script anywhere else is taken to hold one.
     */
    private fun holdsStrayKey(url: HttpUrl, credentials: Credentials?): Boolean {
        val own = credentials?.key?.let { "/$KEYED_SCRIPT/$it/" }
        val written = url.toString()
        val inPlace = own != null && MoodleFileUrls.isSiteOrigin(url) && url.encodedPath.startsWith(own)
        val rest = if (own != null && inPlace) written.replaceFirst(own, "/") else written
        return MoodlePageTexts.holdsAny(rest, listOfNotNull(KEYED_SCRIPT, credentials?.token, credentials?.key))
    }

    /**
     * Whether [url] carries a Moodle credential: a `token` or `wstoken` item or a `/wstoken/`
     * segment, in any case, at any decoded form of the name or segment as written
     * ([MoodleCredentialScrub.decodedForms]), or a user. As iOS's `carriesCredential`.
     */
    private fun carriesCredential(url: HttpUrl): Boolean =
        url.username.isNotEmpty() || url.password.isNotEmpty() ||
            url.encodedQuery?.split('&').orEmpty().any { item ->
                MoodleCredentialScrub.decodedForms(item.substringBefore('=')).any { it.lowercase() in CREDENTIAL_ITEMS }
            } || url.encodedPathSegments.any { segment -> MoodleCredentialScrub.decodedForms(segment).any { it.lowercase() == "wstoken" } }
}
