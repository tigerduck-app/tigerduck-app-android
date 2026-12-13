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
 * Save, and gone with the page. Tokens the browser sign-in got belong to the site they were signed
 * for ([signedFor]): editing the site to another one drops them, and Save refuses them elsewhere.
 * Tokens typed or pasted are the developer's to pair with a site. A certificate pin ([pin]) and
 * the last certificate check belong to the site too, and go with it.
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

    /** The SHA-256 of the leaf the developer chose to trust for this site, kept with it at Save. */
    var pin by mutableStateOf(start?.certSha256)
        private set

    /** The last certificate check of this site, or null before one. */
    var check by mutableStateOf<CertificateCheck?>(null)

    /** The origin the browser sign-in signed [token] and [privateToken] for; null for typed ones. */
    private var signedFor: String? = null

    val origin: HttpUrl? get() = MoodleSite.LocalMoodle.originUrl(site)

    private val originText: String? get() = origin?.let(MoodleSite::originOf)

    /** The site field: another site than the browser's tokens were signed for drops them. */
    fun editSite(text: String) {
        val before = originText
        site = text
        if (originText != before) {
            pin = null
            check = null
        }
        if (signedFor != null && originText != signedFor) {
            token = ""
            privateToken = ""
            signedFor = null
        }
    }

    /** The token field, which also takes the token and private token pasted on one line. */
    fun typeToken(text: String) {
        signedFor = null
        val (first, second) = MoodleLaunchToken.pasted(text)
        if (second == null) token = text.trim() else {
            token = first
            privateToken = second
        }
    }

    fun typePrivateToken(text: String) {
        signedFor = null
        privateToken = text.trim()
    }

    /** Pins [sha256], the leaf a check found, for this site; refused where no pin is taken. */
    fun trust(sha256: String) {
        if (origin?.let { MoodleSite.LocalMoodle.takesPin(it.host) } != true) {
            fail("No certificate pin is taken for NTUST's or TigerDuck's hosts, or a host with built-in pins.")
            return
        }
        pin = sha256
    }

    fun forgetPin() {
        pin = null
    }

    fun badSite() = fail("Enter the site's https address: scheme, host and port, with nothing after.")

    /** What Save keeps, or null with the reason shown: an https origin and both tokens, signed for it. */
    fun target(): MoodleSite.LocalMoodle? {
        val origin = origin ?: return badSite()
        if (token.isBlank() || privateToken.isBlank()) return fail("Both tokens are needed: sign in in the browser, or paste them.")
        signedFor?.takeIf { it != MoodleSite.originOf(origin) }?.let { other ->
            return fail("These tokens were signed for $other, not this site: sign in again here, or paste its tokens.")
        }
        val pin = pin?.takeIf { MoodleSite.LocalMoodle.takesPin(origin.host) }
        return MoodleSite.LocalMoodle(origin, token.trim(), privateToken.trim(), pin)
    }

    /** What the browser sign-in for [signedFor], the origin its page was opened for, gave. */
    fun signedIn(launch: MoodleLaunchToken.Launch, signedFor: String) {
        when (launch) {
            is MoodleLaunchToken.Launch.Tokens -> {
                token = launch.token
                privateToken = launch.privateToken
                this.signedFor = signedFor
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
