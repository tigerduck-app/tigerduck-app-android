package org.ntust.app.tigerduck.network.moodle

import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.ntust.app.tigerduck.shared.tls.pinHostName
import java.net.URI

/**
 * Where a file a Moodle answer lists downloads from, as the Moodle app fetches it: under
 * `tokenpluginfile.php` with the account's private access key in the path, else the web-service
 * path with the token. Either key only ever goes to the Moodle site. Ported from iOS
 * `MoodleFileTransfer.downloadURL`.
 */
object MoodleFileUrls {

    /**
     * [fileUrl] as the website serves it, with no key: the web-service path becomes the web one
     * and a token in it goes. The browser opens it with its own Moodle session.
     */
    fun webUrl(fileUrl: String): String? {
        val url = fileUrl.toHttpUrlOrNull() ?: return null
        if (!isMoodleFile(fileUrl)) return null
        val segments = url.pathSegments.let { if (it.firstOrNull() == "webservice") it.drop(1) else it }
        val builder = HttpUrl.Builder().scheme("https").host(url.host).port(url.port)
        segments.forEach { builder.addPathSegment(it) }
        for (i in 0 until url.querySize) {
            val name = url.queryParameterName(i)
            if (name != "token") builder.addQueryParameter(name, url.queryParameterValue(i))
        }
        return builder.build().toString()
    }

    /**
     * [url] fit to hand to another app, as written unless it carries a credential: a link with
     * nothing to strip comes back byte for byte, its port, case, encoding and fragment untouched.
     *
     * What goes, on Moodle's host (NTUST's or a local site's, either spelled with or without a
     * trailing dot, as OkHttp and a browser read it), whatever the scheme or port: first what the
     * scrub takes off the site's links ([MoodleCredentialScrub.strippedLeaving]: a `/wstoken/`
     * segment, a token name escaped any way, an `autologin.php` link for the page it opens; an
     * address whose path hides a credential goes as the site's front page), then a query entry whose
     * name, at any of its decoded forms, is `token`, `wstoken` or `privatetoken`, and a user. On Moodle's own credential paths, on any host, which covers links from a site the
     * app used before: the same query entries and user, the key of `tokenpluginfile.php/<key>` (the
     * path then `pluginfile.php`'s), the web service's `pluginfile.php` path for the web one once its
     * token goes, and an `autologin.php` link's one-time `key`; the REST script,
     * `webservice/rest/server.php`, is one too. A path is read as the server reads it ([serverPath]).
     * A backslash before the query is a slash to OkHttp and a browser, so such a link goes as they
     * read it. Moodle's links shared from the app ([org.ntust.app.tigerduck.ui.screen.coursemoodle.shareMoodleLink]),
     * and the TigerDuck browser's share, copy, open-elsewhere and leave-for, go through here.
     */
    fun shareable(url: String): String {
        val written = url.toHttpUrlOrNull() ?: return url
        val scrubbed = when {
            isSiteHost(written.host) -> MoodleCredentialScrub.strippedLeaving(url)
            // Another site's goes as written, but a path a backslash separates as a browser reads it.
            MoodleCredentialScrub.hasBackslashInPath(url) -> written.toString()
            else -> url
        }
        val parsed = scrubbed.toHttpUrlOrNull() ?: return scrubbed
        val segments = parsed.pathSegments.filter { it.isNotEmpty() }
        val path = serverPath(parsed)
        val keyInPath = path.firstOrNull() == "tokenpluginfile.php" && path.size >= 2
        val file = if (keyInPath || path.take(2) == WEB_SERVICE_FILE) segments.drop(2) else null
        val autologin = path.take(AUTOLOGIN.size) == AUTOLOGIN
        // `tokenpluginfile.php` with its key in the query, as Moodle writes it without slash arguments, too.
        val credentialPath = file != null || autologin || path.firstOrNull() == "tokenpluginfile.php" || path.take(REST.size) == REST
        // Once scrubbed, never the address as written.
        if (!isSiteHost(parsed.host) && !credentialPath) return scrubbed
        val credentials = (0 until parsed.querySize).filter { i ->
            val name = parsed.queryParameterName(i)
            MoodleCredentialScrub.decodedForms(name).any { it.lowercase() in SHARED_CREDENTIALS } || autologin && name.lowercase() == "key"
        }.toSet()
        val noUser = parsed.username.isEmpty() && parsed.password.isEmpty()
        if (scrubbed == url && credentials.isEmpty() && !keyInPath && noUser) return url
        val builder = parsed.newBuilder().username("").password("")
        if (file != null) builder.encodedPath("/").addPathSegment("pluginfile.php").apply { file.forEach(::addPathSegment) }
        // The entries kept as they were written: one encoded piece per entry, as OkHttp splits them.
        val kept = parsed.encodedQuery?.split('&')?.filterIndexed { i, _ -> i !in credentials }
        return builder.encodedQuery(kept?.takeIf { it.isNotEmpty() }?.joinToString("&")).build().toString()
    }

    /** Whether [host] is Moodle's, NTUST's or the site in use, each a trailing dot aside, in any case. */
    private fun isSiteHost(host: String): Boolean = pinHostName(host).let { it == MoodleSite.NTUST_HOST || it == pinHostName(MoodleSite.host) }

    /** The query items a download request leaves out. */
    private val DROPPED_ITEMS = setOf("token", "wstoken")

    /** The query items that carry a Moodle credential: the web service's token, its own name for it, the private token. */
    private val SHARED_CREDENTIALS = setOf("token", "wstoken", "privatetoken")

    /**
     * [url]'s path as the server reads it: each segment decoded, empty ones and `;` parameters
     * dropped, in any case; any path info after a script stays, as `SiteLogoutRule` reads a logout's.
     */
    private fun serverPath(url: HttpUrl): List<String> =
        url.pathSegments.filter { it.isNotEmpty() }.map { it.substringBefore(';').lowercase() }

    private val WEB_SERVICE_FILE = listOf("webservice", "pluginfile.php")
    private val REST = listOf("webservice", "rest", "server.php")

    /** Moodle's sign-in for the app's links, whose `key` signs in once. */
    private val AUTOLOGIN = listOf("admin", "tool", "mobile", "autologin.php")

    /** Whether [fileUrl] is a file the Moodle site's `pluginfile.php` serves, which takes the key. */
    fun isMoodleFile(fileUrl: String): Boolean = downloadUrl(fileUrl, accessKey = null) != null

    /**
     * The request that downloads [fileUrl], or null for one that is not a stored file of the site
     * ([isStoredFile]), which no key may be sent to: https at the site's exact origin, port
     * included, under `pluginfile.php`, with no dot segment, raw or encoded, as iOS's
     * `downloadRequest` takes since tigerduck-app#1229. With the account's private access key, a GET
     * under `tokenpluginfile.php`, as the Moodle app downloads files. Without it, a POST to the
     * web-service path with [token] in the form, never in the URL, which access logs record;
     * Moodle reads the token from either. A [token] of another site than the one in use, with the
     * key it came with, throws [org.ntust.app.tigerduck.network.MoodleWebserviceError.InvalidToken].
     */
    fun downloadRequest(fileUrl: String, accessKey: String?, token: String): Request? {
        val url = downloadUrl(fileUrl, accessKey) ?: return null
        MoodleWebservice.checkOwned(token)
        val request = Request.Builder().url(url)
        return if (accessKey.isNullOrEmpty()) {
            request.post(FormBody.Builder().add("token", token).build()).build()
        } else {
            request.get().build()
        }
    }

    /** [fileUrl] on the path [downloadRequest] takes, with the key in it when there is one. */
    private fun downloadUrl(fileUrl: String, accessKey: String?): String? {
        if (!isStoredFile(fileUrl)) return null
        val url = fileUrl.toHttpUrlOrNull() ?: return null
        val segments = url.pathSegments
        val rest: List<String> = when {
            segments.size > 2 && segments[0] == "webservice" && segments[1] == "pluginfile.php" ->
                segments.drop(2)
            segments.size > 1 && segments[0] == "pluginfile.php" -> segments.drop(1)
            else -> return null
        }
        val builder = HttpUrl.Builder().scheme("https").host(url.host).port(url.port)
        val key = accessKey?.takeIf { it.isNotEmpty() }
        if (key != null && !isAccessKey(key)) return null
        if (key != null) {
            builder.addPathSegment("tokenpluginfile.php").addPathSegment(key)
        } else {
            builder.addPathSegment("webservice").addPathSegment("pluginfile.php")
        }
        rest.forEach { builder.addPathSegment(it) }
        for (i in 0 until url.querySize) {
            val name = url.queryParameterName(i)
            // The key or the form carries the account's access; no other token rides along, in any
            // case or encoding, as iOS decodes a name.
            if (MoodleCredentialScrub.decodedForms(name).none { it.lowercase() in DROPPED_ITEMS }) {
                builder.addQueryParameter(name, url.queryParameterValue(i))
            }
        }
        val built = builder.build()
        // However the builder resolved a segment, the request stays under its own script.
        val script = if (key != null) "/tokenpluginfile.php/$key/" else "/webservice/pluginfile.php/"
        return built.toString().takeIf { built.encodedPath.startsWith(script) }
    }

    /**
     * Whether [key] has the form of Moodle's private access key, an MD5 in hex, letters and digits
     * alone: nothing a path could read as a segment of its own, such as `..`.
     */
    fun isAccessKey(key: String): Boolean = ACCESS_KEY.matches(key)

    private val ACCESS_KEY = Regex("[A-Za-z0-9]+")

    /**
     * A stored file of the site, which [downloadRequest] fetches: on the site's origin, under its
     * file paths, with no dot segment ([hasDotSegment]). A slash or a percent sign the file's own
     * name holds is its name, as Moodle finds a stored file by name.
     */
    fun isStoredFile(raw: String): Boolean = isUnder(raw, FILE_SOURCES, ::hasDotSegment)

    /**
     * A stored file an image of page text loads from: [isStoredFile]'s rule, and no segment that
     * decodes to a slash at all ([hasUnsafePath]), as iOS's `isFileSource` reads it.
     */
    fun isFileSource(raw: String): Boolean = isUnder(raw, FILE_SOURCES)

    /**
     * HTTPS on the site's host, in any case but written with no trailing dot, which is another name
     * to TLS and cookies, and on its port, with no user information.
     */
    fun isSiteOrigin(url: HttpUrl): Boolean = url.isHttps && url.username.isEmpty() && url.password.isEmpty() &&
        !url.host.endsWith('.') && pinHostName(url.host) == pinHostName(MoodleSite.host) && url.port == MoodleSite.port

    /**
     * Whether [raw], as written, has a path the server, or OkHttp as it parses, could read as
     * another: a `.` or `..` segment, as written or decoded up to three times
     * ([MoodleCredentialScrub.decodedForms], as iOS's `hasUnsafeSegment`) and before any `;`
     * parameter, a segment that decodes to a slash, or a backslash, raw or percent-encoded. One
     * that does not parse counts. The rule for a page's images; a download takes [hasDotSegment].
     */
    fun hasUnsafePath(raw: String): Boolean {
        if ('\\' in raw) return true
        val path = runCatching { URI(raw).rawPath }.getOrNull() ?: return true
        return path.split('/').any { segment ->
            MoodleCredentialScrub.decodedForms(segment).any { name ->
                '/' in name || '\\' in name || name.substringBefore(';') in DOT_SEGMENTS
            }
        }
    }

    /**
     * Whether [raw], as written, has a dot segment a server could resolve out of the file path: a
     * segment that is exactly `.`, `..`, `.;` or `..;`, as iOS's `hasUnsafeSegment` refuses them, at
     * any of its segments' decoded forms ([MoodleCredentialScrub.decodedForms]), a slash one of them
     * decodes to splitting it there; or a backslash, raw or decoded, as iOS refuses. One that does
     * not parse counts. A file's name is none: one holding a slash once decoded, such as
     * `notes%252F2026.pdf`, or starting with dots, such as `..;rubric.pdf`, which Moodle permits.
     */
    fun hasDotSegment(raw: String): Boolean {
        if ('\\' in raw) return true
        val path = runCatching { URI(raw).rawPath }.getOrNull() ?: return true
        return path.split('/').any { segment ->
            MoodleCredentialScrub.decodedForms(segment).any { name ->
                '\\' in name || name.split('/').any { it in EXACT_DOT_SEGMENTS }
            }
        }
    }

    /**
     * Whether [raw] is on the site's origin ([isSiteOrigin]) under one of [paths], with no path
     * [unsafe] reads as another ([hasUnsafePath] unless given).
     */
    internal fun isUnder(raw: String, paths: List<String>, unsafe: (String) -> Boolean = ::hasUnsafePath): Boolean {
        val url = raw.toHttpUrlOrNull() ?: return false
        return isSiteOrigin(url) && !unsafe(raw) && !hasTrailingDotHost(raw) && paths.any { url.encodedPath.startsWith(it) }
    }

    /** Whether [raw]'s host, as written, ends in a dot, which OkHttp may not keep. */
    internal fun hasTrailingDotHost(raw: String): Boolean =
        runCatching { URI(raw).rawAuthority }.getOrNull()?.substringAfterLast('@')?.substringBefore(':')?.endsWith('.') == true

    /** The paths the site serves its stored files under, as written. */
    internal val FILE_SOURCES = listOf("/pluginfile.php/", "/webservice/pluginfile.php/")

    private val DOT_SEGMENTS = setOf(".", "..")

    /** The segments a download refuses, exactly as iOS's `hasUnsafeSegment` names them. */
    private val EXACT_DOT_SEGMENTS = setOf(".", "..", ".;", "..;")
}

/**
 * The type a download of this file can be checked against: the one Moodle lists, unless that is
 * none or its `document/unknown`, which Moodle serves as `application/octet-stream` and so checks
 * nothing.
 */
fun org.ntust.app.tigerduck.network.model.moodle.MoodleFile.checkableMimeType(): String? =
    mimeType?.trim()?.takeUnless {
        it.isEmpty() || it.substringBefore(';').trim().equals("document/unknown", ignoreCase = true)
    }

/** Whether the file's own name says it is a web page. */
fun org.ntust.app.tigerduck.network.model.moodle.MoodleFile.isWebPage(): Boolean =
    name.substringAfterLast('.', "").lowercase() in WEB_PAGE_EXTENSIONS

private val WEB_PAGE_EXTENSIONS = setOf("html", "htm", "shtml", "xhtml", "mht", "mhtml")

/**
 * The extensions of a web page or an SVG, which a browser renders and may run scripts in: such a
 * file never opens in a viewer but goes to the share sheet, as iOS keeps it out of Quick Look.
 */
val SHARED_NOT_VIEWED_EXTENSIONS = WEB_PAGE_EXTENSIONS + "svg"
