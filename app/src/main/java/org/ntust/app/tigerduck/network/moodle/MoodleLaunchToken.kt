package org.ntust.app.tigerduck.network.moodle

import okhttp3.HttpUrl
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * A local Moodle's tokens read off its `launch.php`, as the Moodle app signs in, for Settings ›
 * Developer › Moodle backend (debug builds only). The developer signs in on Moodle's own form in a
 * page of the app's; Moodle then answers with the Moodle app's link, `moodlemobile://token=<base64>`,
 * which holds `md5(wwwroot + passport):::token:::privatetoken`. The page never lets that link leave
 * the app ([isAppLink]), and the password stays in Moodle's page.
 *
 * Its own reader, apart from `MoodleTokenService`'s, which stays NTUST's walk alone.
 */
object MoodleLaunchToken {

    /** What a `moodlemobile://` link gave. */
    sealed interface Launch {
        /** Both tokens, signed for the site and passport asked with. Secrets: [toString] names neither. */
        data class Tokens(val token: String, val privateToken: String) : Launch {
            override fun toString(): String = "Tokens(${token.length} chars, ${privateToken.length} chars)"
        }

        /** No private token: Moodle gives none to a site admin, nor without a fresh sign-in. */
        data object NoPrivateToken : Launch

        /** Signed for another site or passport: the address is not the site's own wwwroot. */
        data object OtherSite : Launch

        data object Unreadable : Launch
    }

    /** 128 random bits in hex, which Moodle signs the answer with: a link made for another ask won't verify. */
    fun newPassport(): String = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

    /** [origin]'s `launch.php`, asking for the Moodle app's service with [passport]. */
    fun launchUrl(origin: HttpUrl, passport: String): String = origin.newBuilder()
        .encodedPath("/")
        .addPathSegments("admin/tool/mobile/launch.php")
        .addQueryParameter("service", "moodle_mobile_app")
        .addQueryParameter("passport", passport)
        .addQueryParameter("urlscheme", URL_SCHEME)
        .build()
        .toString()

    /** Whether [url] is the Moodle app's link, which no page loads and nothing outside the app gets. */
    fun isAppLink(url: String): Boolean = url.startsWith("$URL_SCHEME:", ignoreCase = true)

    /** What [link] holds, checked against [origin], as [MoodleSite.originOf] writes it, and [passport]. */
    fun read(link: String, origin: String, passport: String): Launch {
        val encoded = link.substringAfter("token=", "").trim()
        if (encoded.isEmpty()) return Launch.Unreadable
        val payload = runCatching {
            String(Base64.getDecoder().decode(URLDecoder.decode(encoded.replace("+", "%2B"), "UTF-8")), Charsets.UTF_8)
        }.getOrNull() ?: return Launch.Unreadable
        val parts = payload.split(":::")
        if (parts.size !in 2..3 || parts[1].isBlank()) return Launch.Unreadable
        if (!parts[0].trim().equals(md5(origin + passport), ignoreCase = true)) return Launch.OtherSite
        val privateToken = parts.getOrNull(2)?.trim()?.takeIf { it.isNotEmpty() } ?: return Launch.NoPrivateToken
        return Launch.Tokens(parts[1].trim(), privateToken)
    }

    /**
     * The token and private token [text] holds: both on one line, as `./moodle token <user> --private`
     * prints them, or the token alone.
     */
    fun pasted(text: String): Pair<String, String?> {
        val words = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return (words.getOrNull(0) ?: "") to words.getOrNull(1)
    }

    private fun md5(text: String): String =
        MessageDigest.getInstance("MD5").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private const val URL_SCHEME = "moodlemobile"
}
