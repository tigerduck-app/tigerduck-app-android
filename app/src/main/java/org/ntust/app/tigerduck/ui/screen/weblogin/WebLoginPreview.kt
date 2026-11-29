package org.ntust.app.tigerduck.ui.screen.weblogin

import kotlinx.coroutines.delay
import org.ntust.app.tigerduck.AppUrls
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.weblogin.WebClient
import org.ntust.app.tigerduck.weblogin.WebLoginCode
import org.ntust.app.tigerduck.weblogin.WebLoginSample
import org.ntust.app.tigerduck.weblogin.WebPairing
import org.ntust.app.tigerduck.weblogin.WebPairings
import java.time.Instant

/**
 * Made-up answers for Settings › Developer, in a debug build only, so the page's states can be seen
 * without a TigerSync account: it sends nothing, and approving or denying always lands after a
 * moment. The addresses are documentation's (RFC 5737 and RFC 3849).
 */
internal class WebLoginPreview(private val sample: WebLoginSample) : WebPairings {
    override suspend fun inspect(code: WebLoginCode, signIn: SignIn): WebPairing {
        delay(DELAY_MS)
        val client = when (sample) {
            WebLoginSample.TAIWAN, WebLoginSample.EXPIRING ->
                WebClient("Chrome", "macOS", "Taipei", "Taipei City", "TW", 25.0, 121.5, "203.0.113.0/24")
            WebLoginSample.EAST_ASIA -> WebClient("Edge", "Windows", "Hong Kong", null, "HK", 22.3, 114.2, "192.0.2.0/24")
            WebLoginSample.ABROAD ->
                WebClient("Safari", "iOS", "Frankfurt am Main", "Hesse", "DE", 50.1, 8.7, "2001:db8:1234::/48")
            WebLoginSample.NO_PLACE -> WebClient("Firefox", "Windows", null, null, null, null, null, "198.51.100.0/24")
        }
        val seconds = if (sample == WebLoginSample.EXPIRING) 15L else 120L
        val now = Instant.now()
        return WebPairing("4821", client, now.minusSeconds(3), now.plusSeconds(seconds), seconds)
    }

    override suspend fun approve(code: WebLoginCode, signIn: SignIn): WebPairing = inspect(code, signIn)

    override suspend fun deny(code: WebLoginCode, signIn: SignIn) {
        delay(DELAY_MS)
    }

    companion object {
        /** No pairing's: no real code is this short. */
        const val LINK = "${AppUrls.WEB}/WEBLOGIN#preview"
        private const val DELAY_MS = 800L
    }
}
