package org.ntust.app.tigerduck.ui.screen.debug

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import okhttp3.HttpUrl
import org.ntust.app.tigerduck.network.moodle.MoodleLaunchToken
import org.ntust.app.tigerduck.network.moodle.MoodleSite

/**
 * What the Moodle backend page ([MoodleBackendDebugScreen]) holds as it is filled in: kept only by
 * Save, and gone with the page. Each token the browser sign-in got belongs to the site it was signed
 * for, on its own: editing the site to another one drops a token still bound to the old one, and
 * Save refuses one bound elsewhere. A field holds its binding while its value is the one the browser
 * issued, spaces aside, however it got there again; another value, typed or pasted, is the
 * developer's to pair with a site. Each field answers for itself.
 */
@Stable
internal class MoodleBackendDraft(start: MoodleSite.LocalMoodle?) {
    var site by mutableStateOf(start?.let { MoodleSite.originOf(it.origin) } ?: "")
        private set
    var token by mutableStateOf("")
        private set
    var privateToken by mutableStateOf("")
        private set
    var note by mutableStateOf<String?>(null)
    var error by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)

    /** The origin the browser sign-in signed [token] for; null for a typed or pasted one. */
    private var tokenSignedFor: String? = null

    /** The origin the browser sign-in signed [privateToken] for; null for a typed or pasted one. */
    private var privateTokenSignedFor: String? = null

    /**
     * The pair the last browser sign-in issued, and the origin it was signed for: a field holding
     * its issued value, however it got there again, is bound to that origin.
     */
    private var issuedToken: String? = null
    private var issuedPrivateToken: String? = null
    private var issuedFor: String? = null

    val origin: HttpUrl? get() = MoodleSite.LocalMoodle.originUrl(site)

    private val originText: String? get() = origin?.let(MoodleSite::originOf)

    /** The site field: another site than a browser-issued token was signed for drops that token. */
    fun editSite(text: String) {
        site = text
        if (tokenSignedFor != null && originText != tokenSignedFor) {
            token = ""
            tokenSignedFor = null
        }
        if (privateTokenSignedFor != null && originText != privateTokenSignedFor) {
            privateToken = ""
            privateTokenSignedFor = null
        }
    }

    /** The token field, which also takes the token and private token pasted on one line. */
    fun typeToken(text: String) {
        val (first, second) = MoodleLaunchToken.pasted(text)
        if (second == null) replaceToken(text.trim()) else {
            replaceToken(first)
            replacePrivateToken(second)
        }
    }

    fun typePrivateToken(text: String) = replacePrivateToken(text.trim())

    // A field holding the browser's issued value, spaces aside, is bound to the site it was signed for.
    private fun replaceToken(value: String) {
        token = value
        tokenSignedFor = issuedFor.takeIf { value == issuedToken }
    }

    private fun replacePrivateToken(value: String) {
        privateToken = value
        privateTokenSignedFor = issuedFor.takeIf { value == issuedPrivateToken }
    }

    fun badSite() = fail("Enter the site's https address: scheme, host and port, with nothing after, and not NTUST's or TigerDuck's.")

    /** What Save keeps, or null with the reason shown: an https origin and both tokens, signed for it. */
    fun target(): MoodleSite.LocalMoodle? {
        val origin = origin ?: return badSite()
        if (token.isBlank() || privateToken.isBlank()) return fail("Both tokens are needed: sign in in the browser, or paste them.")
        listOfNotNull(tokenSignedFor, privateTokenSignedFor).firstOrNull { it != MoodleSite.originOf(origin) }?.let { other ->
            return fail("These tokens were signed for $other, not this site: sign in again here, or paste its tokens.")
        }
        return MoodleSite.LocalMoodle(origin, token.trim(), privateToken.trim())
    }

    /** What the browser sign-in for [signedFor], the origin its page was opened for, gave. */
    fun signedIn(launch: MoodleLaunchToken.Launch, signedFor: String) {
        when (launch) {
            is MoodleLaunchToken.Launch.Tokens -> {
                issuedToken = launch.token
                issuedPrivateToken = launch.privateToken
                issuedFor = signedFor
                replaceToken(launch.token)
                replacePrivateToken(launch.privateToken)
                error = null
                note = "Signed in: token ${launch.token.length} chars, private token ${launch.privateToken.length} chars. Save and restart to use them."
            }
            MoodleLaunchToken.Launch.NoPrivateToken -> fail(
                "Moodle gave no private token. It gives none to a site admin, and none without a fresh sign-in: " +
                    "sign in as a seed user who is not an admin. Both tokens are needed.",
            )
            MoodleLaunchToken.Launch.OtherSite -> fail(
                "Moodle signed the token for another address: enter exactly the site's wwwroot (scheme, host and port).",
            )
            MoodleLaunchToken.Launch.Unreadable -> fail("Moodle's answer could not be read.")
        }
    }

    /** Says why a switch did not go: kept nothing, after the school account was or was not signed out. */
    fun failed(applied: MoodleSiteChange.Applied) {
        busy = false
        fail(
            if (applied.signedOut) {
                "The school account was signed out, but the setting could not be kept: the app stays on " +
                    "${MoodleSite.local?.let { MoodleSite.originOf(it.origin) } ?: "NTUST's Moodle"}. Try again, or sign in again."
            } else {
                "Could not keep the setting; nothing changed."
            },
        )
    }

    private fun fail(message: String): MoodleSite.LocalMoodle? {
        error = message
        note = null
        return null
    }
}
