package org.ntust.app.tigerduck.browser

/** What the browser does with a file a page offers. */
sealed interface DownloadPlan {
    /**
     * Saves it to the phone's Downloads as [fileName]. [anyPage]: asked for in a browser the
     * caller left unrestricted, whose every hop may go anywhere. [restriction] follows the launch
     * through redirects, including its first host and any SSO hosts added at opening. Without
     * [withCookies], asked for in a browser opened at risk, it carries none of the browser's cookies
     * and keeps none. With [cookies], asked for in the links browser, it carries and keeps that
     * profile's alone, never the app's own.
     */
    data class Save(
        val url: String,
        val fileName: String,
        val mimeType: String,
        val anyPage: Boolean = false,
        val restriction: BrowserAllowlist? = null,
        val withCookies: Boolean = true,
        val cookies: DownloadCookies? = null,
    ) : DownloadPlan

    /** Not saved: off the allowlist, or not an https file the browser can fetch again (`blob:`, `data:`). */
    data object Refused : DownloadPlan

    /**
     * Not saved, and nothing said: an empty answer with neither a type nor a name, which is no file.
     * A site's sign-in route answers so once signed in, as course evaluation's `Home/Login` does.
     */
    data object Empty : DownloadPlan
}

/** A WebView profile's cookies, as a download carries and keeps them; the links browser's ([DownloadPlan.Save.cookies]). */
interface DownloadCookies {
    /** The cookies [url] is sent, as `CookieManager.getCookie` gives them. */
    fun cookieFor(url: String): String?

    /** Keeps a redirect's Set-Cookie value for the address that sent it, done before it returns. */
    fun keep(url: String, setCookie: String)
}

object BrowserDownloadPlans {
    private const val GENERIC_TYPE = "application/octet-stream"

    /**
     * Unicode's direction marks and overrides: in a name, `invoice` + U+202E + `fdp.apk` reads
     * `invoicekpa.pdf`.
     */
    private val DIRECTION_MARKS = setOf('\u061C', '\u200E', '\u200F', '\u202A', '\u202B', '\u202C', '\u202D', '\u202E', '\u2066', '\u2067', '\u2068', '\u2069')

    /**
     * The plan for a download of [url]: only an https file on a site the
     * allowlist lets in is saved, under the name [guessFileName] makes of it
     * (`URLUtil.guessFileName`), with no direction marks, so it reads as it
     * is where the browser asks and in Downloads, and the type the server
     * gave, or the name's. An answer the WebView says is empty
     * ([contentLength] 0, -1 when it does not know) with neither a type nor a
     * name is none ([DownloadPlan.Empty]).
     */
    fun plan(
        url: String,
        contentDisposition: String?,
        mimeType: String?,
        contentLength: Long = -1,
        allowlist: BrowserAllowlist,
        guessFileName: (url: String, contentDisposition: String?, mimeType: String?) -> String,
        mimeOfExtension: (String) -> String?,
    ): DownloadPlan {
        if (!allowlist.allows(url)) return DownloadPlan.Refused
        val given = mimeType?.substringBefore(';')?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it != GENERIC_TYPE }
        if (contentLength == 0L && given == null && contentDisposition.isNullOrBlank()) return DownloadPlan.Empty
        val name = guessFileName(url, contentDisposition, given).filterNot { it in DIRECTION_MARKS }.trim().ifEmpty { "download" }
        val type = given ?: name.substringAfterLast('.', "").takeIf { it.isNotEmpty() }?.let { mimeOfExtension(it.lowercase()) } ?: GENERIC_TYPE
        return DownloadPlan.Save(url, name, type, anyPage = allowlist.anyPage, restriction = allowlist)
    }
}
