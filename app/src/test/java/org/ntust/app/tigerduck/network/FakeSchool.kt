package org.ntust.app.tigerduck.network

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.internal.OkHttpInternalApi
import okhttp3.internal.connection.RealCall
import okio.Buffer
import org.ntust.app.tigerduck.data.preferences.SsoDeviceCookiePrefs
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * The school as a sign-in meets it, in one process and with made-up pages: ssoam2 with its session
 * (`AuthServer`), its form and its bridge pages, course selection and Moodle, each with a session of
 * its own. It answers through the jar of the client that asks, so what a run holds decides what it
 * is asked for, and it counts every password posted. It follows redirects as that client would.
 */
@OptIn(OkHttpInternalApi::class)
internal class FakeSchool(private val password: String) {

    /** Each password posted to ssoam2, by who was signing in. */
    val passwordPosts = CopyOnWriteArrayList<String>()

    /** Every request, as "METHOD host/path", a followed redirect included. */
    val requests = CopyOnWriteArrayList<String>()

    /** The device cookie each request to ssoam2 carried. */
    val devices = CopyOnWriteArrayList<String?>()

    /** Runs as a password reaches ssoam2, before its answer. */
    var onPost: () -> Unit = {}

    /** Runs as Moodle's launch page is asked for. */
    var onMoodleLaunch: () -> Unit = {}

    /** How many wstokens Moodle has handed out. */
    val tokens = AtomicInteger()

    /** Whether the campus portal answers for course selection without a session of its own. */
    var lapsedGoesToPortal = false

    fun client(jar: CookieJar): OkHttpClient = OkHttpClient.Builder().cookieJar(jar).addInterceptor(::answer).build()

    private class Page(val url: HttpUrl, val html: String, val location: String? = null)

    private fun answer(chain: Interceptor.Chain): Response {
        val client = (chain.call() as RealCall).client
        var request = chain.request()
        var page = serve(request, client.cookieJar)
        while (page.location != null && client.followRedirects) {
            request = Request.Builder().url(page.url.resolve(page.location!!)!!).build()
            page = serve(request, client.cookieJar)
        }
        return Response.Builder().request(chain.request().newBuilder().url(page.url).build()).protocol(Protocol.HTTP_1_1)
            .code(if (page.location != null) 302 else 200).message("OK")
            .apply { page.location?.let { header("Location", it) } }
            .body(page.html.toResponseBody("text/html; charset=utf-8".toMediaType())).build()
    }

    private fun serve(request: Request, jar: CookieJar): Page {
        val url = request.url
        requests += "${request.method} ${url.host}${url.encodedPath}"
        fun page(html: String) = Page(url, "<html><body>$html</body></html>")
        fun to(location: String) = Page(url, "", location)
        fun holds(name: String) = jar.loadForRequest(url).any { it.name == name }
        fun set(name: String, value: String = "made-up") =
            jar.saveFromResponse(url, listOf(Cookie.Builder().name(name).value(value).hostOnlyDomain(url.host).path("/").secure().build()))
        if (url.host == SSO.host) devices += jar.loadForRequest(url).singleOrNull { it.name == SsoDeviceCookiePrefs.NAME }?.value
        return when ("${request.method} ${url.host}${url.encodedPath}") {
            "GET ${SSO.host}/" -> if (holds(SESSION)) to("/Home/Index") else page(form("/"))
            "GET ${SSO.host}/Home/Index" -> if (holds(SESSION)) page("Your applications") else to("/")
            "GET ${SSO.host}/connect/authorize" ->
                if (holds(SESSION)) page(bridge(url.queryParameter("for")!!)) else page(form("${url.encodedPath}?${url.encodedQuery}"))
            "POST ${SSO.host}/account/login" -> {
                val sent = "https://form/?${Buffer().also { request.body!!.writeTo(it) }.readUtf8()}".toHttpUrl()
                val fields = sent.queryParameterNames.associateWith { sent.queryParameter(it) }
                passwordPosts += fields["Username"].orEmpty()
                onPost()
                if (fields["Password"] == password) {
                    set(SESSION)
                    if (!holds(SsoDeviceCookiePrefs.NAME)) set(SsoDeviceCookiePrefs.NAME, "phone")
                    to(fields.getValue("ReturnUrl")!!)
                } else {
                    page("""<div class="validation-summary-errors">${SsoFixtures.WRONG_PASSWORD_LINE}</div>${form("/")}""")
                }
            }
            "GET $SELECTION/", "GET $SELECTION/ChooseList/D01/D01" -> when {
                holds(SITE) -> page("Course selection")
                lapsedGoesToPortal && "D01" in url.encodedPath -> to("https://i.ntust.edu.tw/student")
                else -> to("https://${SSO.host}/connect/authorize?for=$SELECTION")
            }
            "GET i.ntust.edu.tw/student" -> page("The campus portal")
            "POST $SELECTION/signin-oidc" -> {
                set(SITE)
                to("/")
            }
            "GET $MOODLE/admin/tool/mobile/launch.php" -> {
                onMoodleLaunch()
                to("https://${SSO.host}/connect/authorize?for=$MOODLE")
            }
            "POST $MOODLE/auth/oidc/" -> {
                val token = Base64.getEncoder().encodeToString("made-up:::token-${tokens.incrementAndGet()}:::private".toByteArray())
                page("""<a href="moodlemobile://token=$token">Open the app</a>""")
            }
            else -> error("unexpected ${request.method} $url")
        }
    }

    private fun form(returnUrl: String) = """
        <form id="loginForm" action="/account/login" method="post">
          <input type="hidden" name="__RequestVerificationToken" value="made-up-token" />
          <input type="hidden" name="ReturnUrl" value="${returnUrl.replace("&", "&amp;")}" />
          <input type="text" name="Username" />
          <input type="password" name="Password" />
        </form>
    """.trimIndent()

    private fun bridge(host: String) = """
        <form method="post" action="https://$host${if (host == MOODLE) "/auth/oidc/" else "/signin-oidc"}">
          <input type="hidden" name="code" value="made-up-code" />
          <input type="hidden" name="state" value="made-up-state" />
          <input type="hidden" name="iss" value="https://${SSO.host}" />
        </form>
    """.trimIndent()

    companion object {
        val SSO = "https://ssoam2.ntust.edu.tw/".toHttpUrl()
        const val SELECTION = "courseselection.ntust.edu.tw"
        const val MOODLE = "moodle2.ntust.edu.tw"
        const val SESSION = "AuthServer"
        const val SITE = ".AspNetCore.Cookies"
    }
}
