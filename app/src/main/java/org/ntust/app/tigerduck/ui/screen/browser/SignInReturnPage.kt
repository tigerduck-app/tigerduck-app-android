package org.ntust.app.tigerduck.ui.screen.browser

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * The pages a sign-in goes back to: the one a sign-in under way is for ([signInTarget]), and the one
 * the navigation under way asked for ([page]).
 *
 * [page] is as the iPhone's browser keeps it (tigerduck-app#1172): the first page a navigation
 * reaches that a sign-in can go on to ([isReturnPage]), kept through the server's redirects before
 * the navigation commits. A site's own sign-in route on its way to SSO is not it: course
 * evaluation's `Home/Login`, signed in, answers an empty page with no type, which a browser may take
 * for a file.
 *
 * - A redirect keeps the page. A redirect to another site's page a sign-in can go on to takes that
 *   page instead, as Moodle's sign-in goes on only to a Moodle page.
 * - A tap, a page's script, a form, a reload, a step through history or the browser's own load
 *   starts a navigation, and its page with it.
 * - The navigation committing, failing or turning into a download ends it, and its page.
 *
 * [signInTarget] outlives nothing but the sign-in's own navigation: any other that starts drops it,
 * and so does the sign-in's own turning into a download, its page reached as a file.
 *
 * The WebView reports a main-frame request off the main thread, so each call holds the lock.
 */
internal class SignInReturnPage(
    private val isReturnPage: (String) -> Boolean,
    /** Whether [url] is one of the links a site signs the browser in with, which go on to [signInTarget]. */
    private val isSignInLink: (String) -> Boolean = { false },
) {
    /** The page a sign-in goes back to; null when the navigation under way has reached none, or none is under way. */
    @get:Synchronized
    var page: String? = null
        private set

    /**
     * The page the sign-in under way goes on to, which [BrowserSignInFlow] sets before it loads it,
     * or a link that signs in to it: kept through those loads and their redirects, and through a
     * failure, for Retry. Any other navigation that starts drops it, as does its own turning into a
     * download. [BrowserLoads] drops it too, once a page of its site starts.
     */
    @get:Synchronized
    @set:Synchronized
    var signInTarget: String? = null

    /** The address the navigation under way reached last, which its own request, failure or download names. */
    private var reached: String? = null

    /** A navigation starts at [url]. */
    @Synchronized
    fun started(url: String) {
        page = null
        if (url != signInTarget && !isSignInLink(url)) signInTarget = null
        reach(url)
    }

    /**
     * A main-frame request for [url] goes out: the start of a navigation the browser was not asked
     * about (a form's POST, a reload, a step through history), unless [url] is the address the one
     * under way reached, whose own request it is.
     */
    @Synchronized
    fun requested(url: String) {
        if (url != reached) started(url)
    }

    /** The server redirected the navigation under way to [url]. */
    @Synchronized
    fun redirected(url: String) = reach(url)

    /** A page committed: no navigation is under way, whichever it was. */
    @Synchronized
    fun committed() = end()

    /**
     * The navigation that reached [url] failed. One a tap replaced reports its cancellation after the
     * new one started, and leaves the new one as it is.
     */
    @Synchronized
    fun failed(url: String) {
        if (url == reached) end()
    }

    /** The navigation that reached [url] turned into a download: a sign-in it was for is done. */
    @Synchronized
    fun downloaded(url: String) {
        if (url != reached) return
        end()
        signInTarget = null
    }

    private fun reach(url: String) {
        reached = url
        if (isReturnPage(url) && page?.let { hostOf(it) == hostOf(url) } != true) page = url
    }

    private fun end() {
        page = null
        reached = null
    }

    private fun hostOf(url: String): String? = url.toHttpUrlOrNull()?.host?.removeSuffix(".")
}
