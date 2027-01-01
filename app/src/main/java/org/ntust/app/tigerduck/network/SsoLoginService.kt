package org.ntust.app.tigerduck.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.ntust.app.tigerduck.auth.StoredPasswordLatch
import org.ntust.app.tigerduck.auth.PostFailure
import org.ntust.app.tigerduck.auth.postAutomatically
import javax.inject.Inject
import javax.inject.Singleton

/** What a sign-in for the TigerDuck browser hands it: its site's cookies, whether SSO signed the site in, and the app's SSO session ([sso]). */
data class BrowserSiteSession(val cookies: List<Cookie>, val signedIn: Boolean, val sso: List<Cookie> = emptyList())


/**
 * A page behind NTUST SSO, fetched with the session already held when
 * [sessionWarm] says there is one, and with one login and one retry when the
 * request is bounced to SSO anyway.
 *
 * [fetch] returns null for a bounce. [logIn] throws when it cannot log in.
 * Whatever the retry still cannot get past ends in [bounced], as does a
 * bounce after a cold session's login.
 *
 * A login costs a round of the OIDC bridge — the service root, the authorize
 * redirect, the bridge POST — even when the session it checks is fine, so
 * running one ahead of every fetch cost several requests where a warm
 * session needs one.
 * The retry is what makes skipping it safe: [sessionWarm] only says *a*
 * login succeeded within the hour, not that it was to this service.
 */
internal suspend fun <T> fetchWithSsoSession(
    sessionWarm: Boolean,
    logIn: suspend () -> Unit,
    fetch: suspend () -> T?,
    bounced: () -> Nothing,
): T {
    if (!sessionWarm) {
        // A bounce straight after a login of our own is not a stale session,
        // and a second login would only clear the cookies and do it again.
        logIn()
        return fetch() ?: bounced()
    }
    fetch()?.let { return it }
    logIn()
    return fetch() ?: bounced()
}

/**
 * [block] under the lock, unless [isStillWanted] says, once the lock is held, that whoever asked
 * no longer wants it; then [stale] without running it.
 */
internal suspend fun <T> Mutex.lockedUnlessStale(isStillWanted: () -> Boolean, stale: T, block: suspend () -> T): T =
    withLock { if (isStillWanted()) block() else stale }

@Singleton
class SsoLoginService internal constructor(
    private val sessionManager: NtustSessionManager,
    private val passwordLatch: StoredPasswordLatch,
    /** A jar for one sign-in for the TigerDuck browser, its own; see [signInForBrowser]. */
    private val newCookieJar: () -> SignInCookieJar = { SignInCookieJar() },
    private val clientFor: () -> OkHttpClient,
) {
    @Inject
    constructor(sessionManager: NtustSessionManager, passwordLatch: StoredPasswordLatch) :
        this(sessionManager, passwordLatch, clientFor = { sessionManager.client })

    private val client: OkHttpClient get() = clientFor()

    private val pages: SsoPages get() = SsoPages(client)

    // One login at a time. A login that meets the SSO wall clears the whole
    // cookie jar (step 4) before it signs in, which pulled the session out
    // from under any other login running alongside — and Home, the class
    // table and the calendar each started one at the same moment on launch.
    private val loginMutex = Mutex()

    /**
     * Ensures the user is logged in to the given service via NTUST SSO, with
     * the stored account. Returns true on success, throws SsoLoginError on
     * failure. While a failed post of the stored password holds its next post
     * back, it posts none and throws [SsoLoginError.storedPasswordWait]'s
     * error — see [StoredPasswordLatch].
     */
    suspend fun ensureServiceLogin(
        serviceUrl: String,
        studentId: String,
        password: String
    ): Boolean = loginMutex.withLock { logIn(serviceUrl, studentId, password) }

    /**
     * [ensureServiceLogin] for a caller whose account may sign out while it waits for the lock:
     * [isStillWanted] is asked once the lock is held, and a login no longer wanted returns false
     * without a request, rather than signing a departed account in again.
     */
    suspend fun ensureServiceLogin(
        serviceUrl: String,
        studentId: String,
        password: String,
        isStillWanted: () -> Boolean,
    ): Boolean = loginMutex.lockedUnlessStale(isStillWanted, stale = false) {
        logIn(serviceUrl, studentId, password)
    }

    /** Whether the kept school session opens [serviceUrl], through SSO where it must. Posts no password and drops no cookie. */
    suspend fun resumeService(serviceUrl: String): Boolean = loginMutex.withLock {
        withContext(Dispatchers.IO) { pages.opensSignedIn(serviceUrl) }.also { if (it) sessionManager.markLoginSuccess() }
    }

    /**
     * The app's sign-in to SSO again for the TigerDuck browser, whose run found no SSO session it
     * could use: [ensureServiceLogin], [isStillWanted] included, through SSO whatever the app holds
     * of [serviceUrl]'s own site. A session of the site's would let it through with no SSO session
     * renewed, so that site's cookies go first; the app's next call there signs in again through SSO.
     */
    suspend fun renewForBrowser(serviceUrl: String, studentId: String, password: String, isStillWanted: () -> Boolean): Boolean =
        loginMutex.lockedUnlessStale(isStillWanted, stale = false) {
            serviceUrl.toHttpUrlOrNull()?.host?.let(sessionManager::dropCookies)
            logIn(serviceUrl, studentId, password)
        }

    /**
     * [ensureServiceLogin] past the session the jar holds, for the retry of a refused stored
     * password: a session still live lets [ensureServiceLogin] through without a post, which says
     * nothing about the password, so the jar is emptied first, under the same lock. A refusal
     * the school answers is counted; its yes ends nothing yet, and goes to [accepted] instead, as
     * the retry settles the count itself once the Moodle token step is through too
     * ([org.ntust.app.tigerduck.auth.RetrySettlement]). A sign-in that needed no post calls it
     * not at all.
     *
     * [stillRefused] is asked once the lock is held: an automatic sign-in that held it first, and
     * that the school took, settles the refusal, and this then keeps its session and posts nothing.
     * A refusal's wait still holds it back, checked before the jar is emptied: another automatic
     * post refused while this one waited for the lock starts a new wait, and a session no post
     * could replace stays as it is.
     */
    suspend fun signInAgain(
        serviceUrl: String,
        studentId: String,
        password: String,
        accepted: () -> Unit = {},
        stillRefused: () -> Boolean,
    ): Boolean =
        loginMutex.withLock {
            if (!stillRefused()) return@withLock true
            if (passwordLatch.postMustWait()) throw SsoLoginError.storedPasswordWait(passwordLatch.rejection.value)
            sessionManager.invalidateSession()
            logIn(serviceUrl, studentId, password, accepted = accepted)
        }

    /**
     * A sign-in with credentials just entered. [ensureServiceLogin] takes a
     * session the jar already holds as signed in, without submitting the
     * credentials; that is right for the account re-logging itself in, and
     * wrong for someone new, whose sign-in would then pass on the strength
     * of a session left by the account before. So this one empties the jar
     * first. Under the same lock, so a login still running for the account
     * that left finishes before the jar is emptied, not after.
     *
     * It posts the credentials whatever the latch holds, and leaves the latch
     * as it is: the refused password is still the one stored until the
     * sign-in stores the new one, which lifts it (TypedAccountSignIn).
     */
    suspend fun signIn(
        serviceUrl: String,
        studentId: String,
        password: String
    ): Boolean = loginMutex.withLock {
        sessionManager.invalidateSession()
        logIn(serviceUrl, studentId, password, typed = true)
    }

    /**
     * [typed] for credentials the user just entered. Any other login is one
     * the user did not start, and posts no password the school refused.
     * The school taking an automatic post ends the refusals, or with
     * [accepted] goes to it instead: the retry of a refused password settles
     * them itself.
     */
    private suspend fun logIn(
        serviceUrl: String,
        studentId: String,
        password: String,
        typed: Boolean = false,
        accepted: (() -> Unit)? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        // Before anything that could be refused, so a refusal that lands after
        // the user signed in again or signed out latches nothing.
        val latchGeneration = passwordLatch.generation

        // Step 1: Visit service URL
        var (html, url) = pages.visit(serviceUrl)

        // Step 2: Resolve OIDC bridge forms
        val resolved = pages.resolveOIDCBridgeForms(html, url)
        html = resolved.first
        url = resolved.second

        // Step 3: Check if we're on SSO login page
        if (pages.foundSignedIn(serviceUrl, html, url)) {
            sessionManager.markLoginSuccess()
            return@withContext true
        }

        // The session needs the password now, and each refusal of it counts
        // toward the account's lockout, so a refusal's wait holds it back.
        // Before step 4, which would empty the jar for a sign-in that is not
        // going to happen.
        if (!typed && passwordLatch.postMustWait()) throw SsoLoginError.storedPasswordWait(passwordLatch.rejection.value)

        // Step 4: Clear cookies and retry, unless the jar was emptied for this very login: its
        // form is a fresh one already.
        if (!typed && accepted == null) {
            sessionManager.invalidateSession()
            // The bridge's result counts: a bridge POST that lands back on the SSO wall means we
            // aren't actually logged in, so the credentials are submitted below.
            val fresh = pages.visit(serviceUrl).let { pages.resolveOIDCBridgeForms(it.first, it.second) }
            html = fresh.first
            url = fresh.second
            if (pages.foundSignedIn(serviceUrl, html, url)) {
                sessionManager.markLoginSuccess()
                return@withContext true
            }
        }

        // Step 5: Submit login form
        val form = loginForm(html)

        val fields = form.inputs.toMutableList().apply {
            replaceOrAppend("Username", studentId)
            replaceOrAppend("Password", password)
            if (none { it.first == "captcha" }) add("captcha" to "")
        }

        val actionUrl = pages.resolveUrl(form.action, url)
        // The credentials go to the school's sign-in host and nowhere else, whatever the page
        // names as the form's action. As on the iPhone (ssoActionHostAllowlist).
        if (!isSignInHost(actionUrl)) throw SsoLoginError.InvalidResponse()
        if (typed) return@withContext finishSignIn(serviceUrl, answerToPassword(actionUrl, fields))
        // Under the lock every automatic post of the stored password takes, with the refusals and
        // the stored account checked again right before the password goes out: a refusal
        // another sign-in got, the Moodle token renewal's included, has landed by then, and
        // none lands while this one is posting. Only the post and SSO's answer to it: any answer
        // but its form took the password and ends the refusals, whatever the service does next,
        // and only its word that the password is wrong is a LoginFailed (#928). The returns
        // above, which a live session let through without a post, leave them.
        val answer = passwordLatch.postAutomatically(
            generation = latchGeneration,
            studentId = studentId,
            password = password,
            refused = SsoLoginError::storedPasswordWait,
            stale = { SsoLoginError.AccountChanged() },
        ) {
            try {
                answerToPassword(actionUrl, fields).also {
                    if (accepted != null) accepted() else passwordLatch.markAccepted(latchGeneration, studentId, password)
                }
            } catch (e: SsoLoginError.LoginFailed) {
                val failure = PostFailure.refusal(e.reason).also { passwordLatch.markFailed(latchGeneration, studentId, password, it) }
                throw if (failure is PostFailure.WrongPassword) e else SsoLoginError.SignInNotAccepted(e.reason)
            }
        }
        finishSignIn(serviceUrl, answer)
    }

    /**
     * Signs [target]'s school site in for the TigerDuck browser with the SSO session the app
     * already holds, and hands back what the site set, its session, with that SSO session.
     *
     * The run has a jar of its own ([newCookieJar]) that starts with the cookies the app's shared
     * jar sends SSO and nothing else: ssoam2's own, and the whole school domain's, where ssoam2
     * keeps its session (`AuthServer`) and without which it asks for the password. As in any
     * browser, those go to the site on the way too. Nothing goes back into the shared jar but the
     * phone's device cookie, if SSO sets a new one ([withDeviceCookieOf]): the
     * site's session is never one the app's own calls also use. What it hands back is what
     * [target]'s host set for itself alone: not SSO's, not another host's met on the way, and not
     * one scoped to reach the school's other sites. The SSO session it hands back is the one it
     * started with, nothing set on the way, and without the device cookie: SSO asks for that where a
     * password is posted, which the session spares the browser. The calls go out apart from the
     * caller ([awaitApart]), so cancelling it, as a timeout does, cancels them.
     *
     * No password is posted, and none is filled into a page: SSO asking for one ends the run
     * ([SsoLoginError.SessionMissing]), and so does ssoam's NetIQ page, which only a person signs
     * in to ([SsoLoginError.InteractiveLoginRequired]). A page that asks for no sign-in hands
     * back whatever its site set, as not [BrowserSiteSession.signedIn].
     */
    suspend fun signInForBrowser(target: String): BrowserSiteSession {
        val site = target.toHttpUrlOrNull() ?: throw SsoLoginError.InvalidResponse()
        val host = site.host.lowercase()
        val jar = newCookieJar()
        val calls = RunningCalls()
        return awaitApart(calls::cancelAll) {
            // In here, off the caller's thread: the phone's device cookie may be read from the disk.
            val sso = client.cookieJar.loadForRequest(SSO_SITE).withoutDeviceCookie()
            jar.saveFromResponse(SSO_SITE, sso)
            val run = SsoPages(client.newBuilder().cookieJar(jar.withDeviceCookieOf(client.cookieJar)).eventListener(calls).build())
            val (html, url) = run.fetchPage(target)
            // The site sent the browser through SSO, which signed it in, as against a page that asks for no sign-in.
            val throughSso = HtmlParser.isSsoHost(url.host)
            val (landedHtml, landed) = run.resolveOIDCBridgeForms(html, url)
            if (HtmlParser.findFormById(landedHtml, "IDPLogin") != null) throw SsoLoginError.InteractiveLoginRequired()
            if (HtmlParser.isSsoHost(landed.host)) throw SsoLoginError.SessionMissing()
            BrowserSiteSession(jar.setBy(host).filter { it.domain.equals(host, ignoreCase = true) }, signedIn = throughSso, sso = sso)
        }
    }

    /**
     * The sign-in form on [html]. ssoam's NetIQ Access Manager page (`id="IDPLogin"`) binds its
     * submit control to an invisible reCAPTCHA that only a person's click passes, so no password
     * goes there and nothing was authenticated: this must not read as success, as sign-in and
     * scrapers need a real session. In the TigerDuck browser the student signs in there by hand.
     */
    private fun loginForm(html: String): HtmlParser.FormData {
        HtmlParser.findFormById(html, "loginForm")?.let { return it }
        if (HtmlParser.findFormById(html, "IDPLogin") != null) throw SsoLoginError.InteractiveLoginRequired()
        throw SsoLoginError.LoginFormNotFound()
    }

    /**
     * Step 5: posts the sign-in form's [fields] to [actionUrl] and reads SSO's answer to it, its
     * redirect followed. Throws [SsoLoginError.LoginFailed] with the school's message when SSO kept
     * the sign-in on its form, whatever the message says and whatever its status; [logIn] tells a
     * wrong password apart. A failure status with any other page (an expired form's 400, a 403) is
     * [SsoLoginError.HttpStatus], never SSO taking the password (#928). Any other answer, the
     * bridge on to the service above all, is SSO taking it.
     */
    private fun answerToPassword(actionUrl: HttpUrl, fields: List<Pair<String, String>>): Pair<String, HttpUrl> {
        val (html, url, code) = postLoginForm(actionUrl, fields)
        if (HtmlParser.isSSOLoginPage(html, url)) throw SsoLoginError.LoginFailed(HtmlParser.loginErrorMessage(html))
        if (code !in ANSWERED && !isSsoHome(url)) throw SsoLoginError.HttpStatus(code)
        return html to url
    }

    /**
     * Steps 6 and 7, once SSO took the password: the bridge forms on to the service, which signs the
     * session in. What fails from here, the service's own 5xx say, is the service's, never the
     * password's, and SSO's form again is the service sending the sign-in back, not a refusal. SSO
     * itself has no bridge: its home page says it, asked for once more where the answer was another page.
     */
    private fun finishSignIn(serviceUrl: String, answer: Pair<String, HttpUrl>): Boolean {
        val (html, url) = pages.resolveOIDCBridgeForms(answer.first, answer.second)
        if (HtmlParser.isSSOLoginPage(html, url)) throw SsoLoginError.InvalidResponse()
        if (!pages.foundSignedIn(serviceUrl, html, url)) {
            val (again, landed) = pages.visit(serviceUrl)
            if (!pages.foundSignedIn(serviceUrl, again, landed)) throw SsoLoginError.InvalidResponse()
        }
        sessionManager.markLoginSuccess()
        return true
    }

    /**
     * The sign-in form's POST, which carries the password: no redirect sends the form on to
     * another address, and one that would ends the sign-in ([executeSignInFormPost]). The answer's
     * page, address and status; a 5xx, a 408 or a 429 throws first,
     * but for the home page's: SSO sends there only a session it signed in.
     */
    private fun postLoginForm(url: HttpUrl, fields: List<Pair<String, String>>): Triple<String, HttpUrl, Int> {
        try {
            val body = FormBody.Builder().apply {
                fields.forEach { (name, value) -> add(name, value) }
            }.build()
            val request = Request.Builder().url(url).post(body).build()
            val response = client.executeSignInFormPost(request) ?: throw SsoLoginError.InvalidResponse()
            response.use {
                if (!isSsoHome(it.request.url)) SsoLoginError.checkStatus(it)
                return Triple(it.body.string(), it.request.url, it.code)
            }
        } catch (e: SsoLoginError) {
            throw e
        } catch (e: java.io.IOException) {
            throw SsoLoginError.NetworkError(e)
        }
    }

    private fun MutableList<Pair<String, String>>.replaceOrAppend(name: String, value: String) {
        val idx = indexOfFirst { it.first == name }
        if (idx >= 0) this[idx] = name to value
        else add(name to value)
    }
}

/** Where the sign-in form may post the credentials: the school's sign-in host, over HTTPS. */
internal fun isSignInHost(url: HttpUrl): Boolean = url.isHttps && url.host == SIGN_IN_HOST

private const val SIGN_IN_HOST = "ssoam2.ntust.edu.tw"

/** The statuses an answer to the password may take it with: a 2xx, or a redirect's. */
private val ANSWERED = 200..399

/** The sign-in host's site, whose cookies the app's shared jar sends SSO. */
internal val SSO_SITE: HttpUrl = "https://$SIGN_IN_HOST/".toHttpUrl()
