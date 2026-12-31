package org.ntust.app.tigerduck.ui.screen.browser

import android.os.Bundle
import org.ntust.app.tigerduck.browser.sites.BrowserSchoolSites
import java.util.UUID

/**
 * The page the browser puts back when it is recreated: the WebView's saved state, the sign-out
 * generation it belongs to ([BrowserSession.generation]), and a sign-in's target if one was under
 * way. A recreated browser holds it until its page has started, so a save in between keeps it.
 * [url] is the page shown, and [process] names the run of the app it was saved in.
 */
internal class SavedPage(
    val webState: Bundle,
    val session: Int,
    val signInTarget: String?,
    val url: String? = null,
    private val process: String? = THIS_PROCESS,
) {
    /**
     * Whether it is put back in [session]: a page from before a sign-out is not, nor, once the app
     * was ended, one of a site whose sign-in ended with it (`SchoolSite.signsInAnew`).
     */
    fun returnsTo(session: Int): Boolean =
        this.session == session && (process == THIS_PROCESS || url?.let(BrowserSchoolSites::forUrl)?.signsInAnew != true)

    fun writeTo(out: Bundle) {
        out.putInt(KEY_SESSION, session)
        out.putBundle(KEY_WEB_STATE, webState)
        out.putString(KEY_URL, url)
        out.putString(KEY_PROCESS, process)
        signInTarget?.let { out.putString(KEY_SIGN_IN_TARGET, it) }
    }

    companion object {
        private const val KEY_WEB_STATE = "web_state"
        private const val KEY_SIGN_IN_TARGET = "sign_in_target"
        private const val KEY_SESSION = "session"
        private const val KEY_URL = "url"
        private const val KEY_PROCESS = "process"
        private val THIS_PROCESS = UUID.randomUUID().toString()

        /** The page [state] holds, or null when it holds none. */
        fun readFrom(state: Bundle?): SavedPage? {
            val webState = state?.getBundle(KEY_WEB_STATE) ?: return null
            if (!state.containsKey(KEY_SESSION)) return null
            return SavedPage(
                webState, state.getInt(KEY_SESSION), state.getString(KEY_SIGN_IN_TARGET), state.getString(KEY_URL), state.getString(KEY_PROCESS),
            )
        }
    }
}
