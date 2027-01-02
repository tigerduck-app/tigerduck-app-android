package org.ntust.app.tigerduck.network.moodle

import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.ntust.app.tigerduck.browser.await

/**
 * The picture of any student of the site by their Moodle user, whom a pen pal's record names: Moodle
 * sends it to anyone, so the request carries no token, no key and no cookie of the student's sign-in. Only a redirect to a picture a
 * student uploaded is followed ([MoodleJson.isOwnPicture]). Ported from iOS
 * `MoodleCourseMembersService.publicPicture`.
 */
internal object MoodlePublicPicture {

    /** The student keeps Moodle's default picture, or no longer has one. */
    class NoOwnPicture : Exception("the student uploaded no picture")

    fun address(userId: Int): HttpUrl = "${MoodleSite.origin}/user/pix.php/$userId/f1.jpg".toHttpUrl()

    /**
     * The picture's bytes, sent for only while [isCurrent]: the 100 px size, or with [large] the 512 px
     * one. The public address knows no large size, which is beside the picture the address leads to;
     * with none there, the small one. Throws [NoOwnPicture] for a student without a picture of theirs.
     */
    suspend fun load(app: OkHttpClient, userId: Int, large: Boolean, isCurrent: () -> Boolean): ByteArray {
        // The app's own client otherwise: its pins, its demo's refusal and its user agent.
        val client = app.newBuilder().cookieJar(CookieJar.NO_COOKIES).build()
        val (small, source) = fetch(client, address(userId), isCurrent)
        if (!large) return small
        val beside = largePictureUrl(source.toString())
        return if (beside == source.toString()) small else fetch(client, beside.toHttpUrl(), isCurrent).first
    }

    /** The picture at [url] and where it was in the end. */
    private suspend fun fetch(client: OkHttpClient, url: HttpUrl, isCurrent: () -> Boolean): Pair<ByteArray, HttpUrl> {
        val noRedirects = MoodleFileRedirects.client(client)
        var next = MoodleFileRedirects.boundTo(Request.Builder().url(url).build(), isCurrent)
        repeat(MoodleFileRedirects.MAX_HOPS + 1) {
            val call = noRedirects.newCall(next)
            val response = call.await()
            if (!response.isRedirect && !isThemeDefault(response)) return MoodleInlineImage.readImage(call, response) to next.url
            next = MoodleInlineImage.leftBehind(call, response) { left ->
                MoodleFileRedirects.next(left, staysOnFiles = true)?.takeIf { MoodleJson.isOwnPicture(it.url.toString()) }
            } ?: throw NoOwnPicture()
        }
        throw NoOwnPicture()
    }

    /** Moodle lets the theme's default picture be kept for 14 days, and an uploaded one for a year. */
    private fun isThemeDefault(response: Response): Boolean =
        response.header("Cache-Control")?.contains("max-age=1209600") == true
}

/** Moodle's 512 px size of a member's picture: `f3` where the list's is `f1`. */
internal fun largePictureUrl(url: String): String = url.replace(Regex("/f1(?=[?#]|$)"), "/f3")
