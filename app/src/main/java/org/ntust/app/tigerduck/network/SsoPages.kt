package org.ntust.app.tigerduck.network

import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.ntust.app.tigerduck.shared.CredentialPost
import org.ntust.app.tigerduck.shared.executeCredentialPost

/**
 * The pages an SSO sign-in walks, on [client]: the app's shared session for [SsoLoginService]'s
 * sign-ins, and a jar of its own for [SsoLoginService.signInForBrowser]. Nothing here carries a
 * password; the sign-in form's POST is [SsoLoginService]'s.
 */
internal class SsoPages(private val client: OkHttpClient) {

    fun fetchPage(url: String): Pair<String, HttpUrl> = get(client, url) { it.body.string() to it.request.url }

    private fun <T> get(client: OkHttpClient, url: String, read: (Response) -> T): T {
        try {
            val request = Request.Builder().url(url).get().build()
            client.newCall(request).execute().use { response ->
                SsoLoginError.checkStatus(response)
                return read(response)
            }
        } catch (e: SsoLoginError) {
            throw e
        } catch (e: java.io.IOException) {
            throw SsoLoginError.NetworkError(e)
        }
    }

    /**
     * [fetchPage], but SSO's own front page stops at its redirect to its home page, which only a
     * session gets: that says all a sign-in asks, without the page behind it.
     */
    fun visit(url: String): Pair<String, HttpUrl> {
        if (!isSsoItself(url)) return fetchPage(url)
        val still = client.newBuilder().followRedirects(false).followSslRedirects(false).build()
        val (page, next) = get(still, url) { response ->
            val next = response.header("Location")?.takeIf { response.isRedirect }?.let(response.request.url::resolve)
            (response.body.string() to response.request.url) to next
        }
        return when {
            next == null -> page
            isSsoHome(next) -> "" to next
            else -> fetchPage(next.toString())
        }
    }

    /**
     * Whether a visit to [serviceUrl] that ended on [url] with [html] found the session signed in: a
     * service's by any page but SSO's form, SSO itself by its home page alone.
     */
    fun foundSignedIn(serviceUrl: String, html: String, url: HttpUrl): Boolean =
        !HtmlParser.isSSOLoginPage(html, url) && (!isSsoItself(serviceUrl) || isSsoHome(url))

    /** Whether the session held opens [serviceUrl], through SSO where it must. Posts SSO's bridge forms, never its sign-in form. */
    fun opensSignedIn(serviceUrl: String): Boolean {
        val (html, url) = visit(serviceUrl).let { resolveOIDCBridgeForms(it.first, it.second) }
        return foundSignedIn(serviceUrl, html, url)
    }

    private fun isSsoItself(serviceUrl: String): Boolean = serviceUrl.toHttpUrlOrNull()?.host == SSO_SITE.host

    fun resolveOIDCBridgeForms(
        html: String,
        url: HttpUrl,
        maxSteps: Int = 3,
    ): Pair<String, HttpUrl> {
        var currentHtml = html
        var currentUrl = url
        repeat(maxSteps) {
            if (HtmlParser.isSSOLoginPage(currentHtml, currentUrl)) return currentHtml to currentUrl
            val form =
                HtmlParser.findOIDCBridgeForm(currentHtml) ?: return currentHtml to currentUrl
            val actionUrl = resolveUrl(form.action, currentUrl)
            // What the bridge carries passes the sign-in on, so it goes to the school's hosts over
            // HTTPS and nowhere else, whatever the page names as the form's action. As on the
            // iPhone.
            if (!CredentialPost.isSchoolTarget(actionUrl)) throw SsoLoginError.InvalidResponse()
            val (newHtml, newUrl) = postForm(actionUrl, form.inputs)
            currentHtml = newHtml
            currentUrl = newUrl
        }
        return currentHtml to currentUrl
    }

    /**
     * A bridge form's POST, which carries the ID token or the code the school hands the service: no
     * redirect sends the form on, and one that would ends the sign-in ([executeCredentialPost]).
     */
    private fun postForm(url: HttpUrl, fields: List<Pair<String, String>>): Pair<String, HttpUrl> {
        try {
            val body = FormBody.Builder().apply {
                fields.forEach { (name, value) -> add(name, value) }
            }.build()

            val request = Request.Builder()
                .url(url)
                .post(body)
                .build()

            val response = client.executeCredentialPost(request) ?: throw SsoLoginError.InvalidResponse()
            response.use {
                SsoLoginError.checkStatus(it)
                val html = it.body.string()
                return html to it.request.url
            }
        } catch (e: SsoLoginError) {
            throw e
        } catch (e: java.io.IOException) {
            throw SsoLoginError.NetworkError(e)
        }
    }

    fun resolveUrl(path: String, base: HttpUrl): HttpUrl {
        return try {
            if (path.startsWith("http://") || path.startsWith("https://")) {
                path.toHttpUrl()
            } else {
                base.newBuilder(path)?.build() ?: base
            }
        } catch (e: IllegalArgumentException) {
            base
        }
    }
}

/** Where SSO's front page sends a browser it holds a session for, and no other. */
internal fun isSsoHome(url: HttpUrl): Boolean =
    url.host == SSO_SITE.host && url.encodedPath.startsWith("/Home/Index", ignoreCase = true)
