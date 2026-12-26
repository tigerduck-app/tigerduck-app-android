package org.ntust.app.tigerduck.network.moodle

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.browser.BrowserAllowlist
import org.ntust.app.tigerduck.browser.BrowserPageScripts
import org.ntust.app.tigerduck.browser.BrowserRouting
import org.ntust.app.tigerduck.browser.BrowserSignInHosts
import org.ntust.app.tigerduck.browser.CertificateRefusal
import org.ntust.app.tigerduck.browser.MoodleBrowserSignIn
import org.ntust.app.tigerduck.browser.SchoolBrowserSignIn
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.debug.DebugFixtureStore
import org.ntust.app.tigerduck.debug.DemoModeInterceptor
import org.ntust.app.tigerduck.network.NtustSessionManager
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodlePage
import org.ntust.app.tigerduck.util.JvmContext

/**
 * With no local Moodle set, as in every release build, each check that moved to [MoodleSite]
 * answers as the NTUST check it replaced did (029be1e6d), alternate ports and all: each is held
 * here against a copy of the old code over the same addresses. The one change since is a file
 * download, which takes the site's exact origin, as iOS's has since tigerduck-app#1229. A local
 * site's exact origin is [LocalMoodleSiteTest]'s.
 */
class NtustMoodleChecksTest {

    private val urls = listOf(
        "https://moodle2.ntust.edu.tw/pluginfile.php/1/mod_resource/content/0/a.pdf",
        "https://moodle2.ntust.edu.tw/webservice/pluginfile.php/1/mod_forum/attachment/2/a.pdf?token=old&forcedownload=1",
        "https://moodle2.ntust.edu.tw:8443/pluginfile.php/1/a.pdf",
        "https://moodle2.ntust.edu.tw:443/course/view.php?id=2",
        "https://moodle2.ntust.edu.tw:8443/course/view.php?id=2",
        "https://MOODLE2.ntust.edu.tw/pluginfile.php/5/user/icon/boost/f1",
        "https://moodle2.ntust.edu.tw:8443/pluginfile.php/5/user/icon/boost/f1",
        "https://moodle2.ntust.edu.tw/webservice/pluginfile.php/5/user/icon/f1",
        "https://moodle2%2Entust.edu.tw/pluginfile.php/5/user/icon/f1",
        "https://moodle2.ntust.edu.tw/theme/image.php/moove/core/1/u/f1",
        "http://moodle2.ntust.edu.tw/pluginfile.php/1/a.pdf",
        "http://moodle2.ntust.edu.tw/course/view.php?id=2",
        "https://user:pw@moodle2.ntust.edu.tw/course/view.php?id=2",
        "https://moodle2.ntust.edu.tw./course/view.php?id=2",
        "https://x.moodle2.ntust.edu.tw/pluginfile.php/1/a.pdf",
        "https://moodle2.ntust.edu.tw.example.com/pluginfile.php/1/a.pdf",
        "https://example.com/pluginfile.php/1/a.pdf",
        "https://moodle2.ntust.edu.tw/login/index.php",
        "https://moodle2.ntust.edu.tw/login/logout.php?sesskey=x",
        "https://moodle2.ntust.edu.tw:8443/login/index.php",
        "http://moodle2.ntust.edu.tw/login/index.php",
        "https://moodle2.ntust.edu.tw/admin/tool/mobile/autologin.php?key=k",
        "https://moodle2.ntust.edu.tw:8443/admin/tool/mobile/autologin.php?key=k",
        "https://moodle2.ntust.edu.tw/auth/oidc/?source=loginpage",
        "https://i.ntust.edu.tw/student",
        "https://i.ntust.edu.tw/Logout.aspx",
        "https://stuinfosys.ntust.edu.tw/x?action=logout",
        "https://localhost:8443/course/view.php?id=2",
        "not a url",
    )

    private fun <T> assertSame(name: String, new: (String) -> T, old: (String) -> T) =
        urls.forEach { assertEquals("$name($it)", old(it), new(it)) }

    @Test
    fun `no local Moodle is set here`() = assertNull(MoodleSite.local)

    @Test
    fun `file downloads take NTUST's exact origin, as before but for another port, which iOS refuses since tigerduck-app#1229`() {
        val otherPort = { url: String -> url.toHttpUrlOrNull()?.port.let { it != null && it != 443 } }
        assertTrue(urls.any { otherPort(it) && Old.downloadUrl(it, null) != null })
        assertSame("downloadRequest(key)", { MoodleFileUrls.downloadRequest(it, "abc", "tok")?.url?.toString() }) {
            if (otherPort(it)) null else Old.downloadUrl(it, "abc")
        }
        assertSame("downloadRequest(token)", { MoodleFileUrls.downloadRequest(it, null, "tok")?.url?.toString() }) {
            if (otherPort(it)) null else Old.downloadUrl(it, null)
        }
        assertSame("isMoodleFile", MoodleFileUrls::isMoodleFile) { !otherPort(it) && Old.downloadUrl(it, null) != null }
    }

    @Test
    fun `autologin signs in on port 443 alone, and its link goes to NTUST's host on any port, as before`() {
        assertSame("isSignInTarget", MoodleAutologin::isSignInTarget, Old::isSignInTarget)
        assertSame("signedInUrl", { link -> MoodleAutologin.signedInUrl(MoodleAutologin.Key(7, "k", link), "https://moodle2.ntust.edu.tw/my/") != null }, Old::autologinLinkOk)
    }

    @Test
    fun `a member's own picture is one on NTUST's host on any port, as before`() =
        assertSame("isOwnPicture", MoodleJson::isOwnPicture, Old::isOwnPicture)

    @Test
    fun `the browser classifies Moodle's pages as before`() {
        assertSame("isMoodle", MoodleBrowserSignIn::isMoodle, Old::isMoodle)
        assertSame("isMoodleSignInPage", MoodleBrowserSignIn::isMoodleSignInPage, Old::isMoodleSignInPage)
        assertSame("isMoodleReturnPage", MoodleBrowserSignIn::isMoodleReturnPage) { Old.isSignInTarget(it) && it.toHttpUrlOrNull()?.encodedPath?.lowercase()?.startsWith("/auth/") != true }
        assertSame("isMoodleSignInLink", MoodleBrowserSignIn::isMoodleSignInLink) { Old.isMoodle(it) && it.toHttpUrlOrNull()?.encodedPath?.lowercase()?.startsWith("/admin/tool/mobile/") == true }
        assertSame("signsInFrom", { moodleSignIn.signsInFrom(it) }, SchoolBrowserSignIn::isSchool)
        assertSame("isMoodleLogout", BrowserRouting::isMoodleLogout, Old::isMoodleLogout)
        assertSame("isSchoolLogout", BrowserRouting::isSchoolLogout, Old::isSchoolLogout)
        assertSame("allows", BrowserAllowlist.DEFAULT::allows, Old::allows)
    }

    @Test
    fun `the browser's scripts and signed-in hosts name NTUST's Moodle as before`() {
        assertEquals(setOf("https://moodle2.ntust.edu.tw"), BrowserPageScripts.TOUCH_PAN_ORIGINS)
        assertEquals(setOf("https://moodle2.ntust.edu.tw"), BrowserPageScripts.TOUCH_FOCUS_ORIGINS)
        assertEquals(setOf("https://moodle2.ntust.edu.tw", "http://moodle2.ntust.edu.tw"), BrowserPageScripts.HIDE_LOGOUT_ORIGINS)
        assertTrue(BrowserPageScripts.HIDE_SCHOOL_LOGOUT.contains("var moodle = 'moodle2.ntust.edu.tw';"))
        assertEquals(Old.LOGOUT_SELECTOR, BrowserPageScripts.LOGOUT_SELECTOR)
        assertTrue("moodle2.ntust.edu.tw" in BrowserSignInHosts)
        // A refused certificate on NTUST's host opens its front page on the default port, as before.
        listOf("https://moodle2.ntust.edu.tw/my/?token=x", "https://moodle2.ntust.edu.tw:8443/my/").forEach {
            assertEquals(it, "https://moodle2.ntust.edu.tw/", CertificateRefusal(it, "ab").pageToOpen)
        }
    }

    @Test
    fun `the Moodle app's user agent goes to any host ending in NTUST's Moodle host, as before`() {
        val hosts = listOf("moodle2.ntust.edu.tw", "x.moodle2.ntust.edu.tw", "xmoodle2.ntust.edu.tw", "ssoam2.ntust.edu.tw", "localhost")
        hosts.forEach { host ->
            val sent = userAgentTo(host)
            assertEquals(host, host.endsWith("moodle2.ntust.edu.tw"), sent.contains("MoodleMobile"))
        }
    }

    @Test
    fun `addresses and links name NTUST's site as before`() {
        listOf(
            "https://moodle2.ntust.edu.tw/mod/assign/view.php?id=9",
            "http://moodle2.ntust.edu.tw/mod/assign/view.php?id=9",
            "https://moodle2.ntust.edu.tw:8443/mod/assign/view.php?id=9",
            "/mod/assign/view.php?id=9",
        ).forEach { url ->
            assertEquals(url, Old.moodleDeepLink(url), Assignment("1", "C", "N", "T", null, moodleUrl = url).moodleDeepLink)
        }
        assertEquals("moodlemobile://https://moodle2.ntust.edu.tw?redirect=/mod/assign/view.php?id%3D9", MoodlePage.deepLink(MoodlePage.assignment(9)))
        assertEquals("https://moodle2.ntust.edu.tw/mod/assign/view.php?id=9", MoodlePage.webUrl(MoodlePage.assignment(9)))
        assertEquals("https://moodle2.ntust.edu.tw/webservice/rest/server.php?moodlewsrestformat=json&wsfunction=f", MoodleWebservice.url("f"))
        assertEquals("https://moodle2.ntust.edu.tw/webservice/upload.php", MoodleWebservice.UPLOAD_URL)
    }

    @Test
    fun `NTUST's site takes any token, as before`() {
        listOf("tok", "local-made-up", "x").forEach { assertTrue(MoodleSite.ownsToken(it)) }
    }

    private val moodleSignIn = MoodleBrowserSignIn(
        MoodleAutologin(
            keySource = { error("no key asked for") },
            scope = CoroutineScope(Dispatchers.Unconfined),
            currentSignIn = { error("no key asked for") },
            hasPrivateToken = { false },
            canFetchPrivateToken = { false },
            fetchPrivateToken = { false },
        ),
    )

    /** The User-Agent the app's school client sends [host], read past every interceptor of its own. */
    private fun userAgentTo(host: String): String {
        val context = JvmContext()
        val manager = NtustSessionManager(AppPreferences(context), DemoModeInterceptor(DebugFixtureStore(context)))
        var sent = ""
        val client = manager.client.newBuilder().addInterceptor { chain ->
            sent = chain.request().header("User-Agent").orEmpty()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(204).message("")
                .body(ByteArray(0).toResponseBody()).build()
        }.build()
        client.newCall(Request.Builder().url("https://$host/").build()).execute().close()
        return sent
    }

    /**
     * The checks as they were before MoodleSite (029be1e6d), as equivalent copies: verbatim but for
     * the constants' names, except [allows], with the default allowlist's one entry written out, and
     * [isMoodleLogout], with SchoolSite.isLogout's rule matching written out for Moodle's two rules.
     */
    private object Old {
        const val SITE = "https://moodle2.ntust.edu.tw"
        const val SITE_HOST = "moodle2.ntust.edu.tw"

        fun downloadUrl(fileUrl: String, accessKey: String?): String? {
            val url = fileUrl.toHttpUrlOrNull() ?: return null
            if (url.scheme != "https" || url.host.lowercase() != SITE_HOST) return null
            val segments = url.pathSegments
            val rest: List<String> = when {
                segments.size > 2 && segments[0] == "webservice" && segments[1] == "pluginfile.php" -> segments.drop(2)
                segments.size > 1 && segments[0] == "pluginfile.php" -> segments.drop(1)
                else -> return null
            }
            val builder = okhttp3.HttpUrl.Builder().scheme("https").host(url.host).port(url.port)
            val key = accessKey?.takeIf { it.isNotEmpty() }
            if (key != null) builder.addPathSegment("tokenpluginfile.php").addPathSegment(key) else builder.addPathSegment("webservice").addPathSegment("pluginfile.php")
            rest.forEach { builder.addPathSegment(it) }
            for (i in 0 until url.querySize) {
                val name = url.queryParameterName(i)
                if (name != "token") builder.addQueryParameter(name, url.queryParameterValue(i))
            }
            return builder.build().toString()
        }

        fun isSignInTarget(url: String): Boolean {
            val parsed = url.toHttpUrlOrNull() ?: return false
            if (parsed.scheme != "https" || parsed.port != 443) return false
            if (!parsed.host.equals(SITE_HOST, ignoreCase = true)) return false
            if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return false
            val path = parsed.encodedPath.lowercase()
            return listOf("/login/", "/admin/tool/mobile/").none { path.startsWith(it) }
        }

        fun autologinLinkOk(link: String): Boolean {
            val parsed = link.toHttpUrlOrNull() ?: return false
            return !(parsed.scheme != "https" || !parsed.host.equals(SITE_HOST, ignoreCase = true))
        }

        fun isOwnPicture(url: String): Boolean {
            val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return false
            if (uri.scheme?.lowercase() != "https" || uri.host?.lowercase() != SITE_HOST) return false
            val path = uri.rawPath.orEmpty()
            return (path.startsWith("/pluginfile.php/") || path.startsWith("/webservice/pluginfile.php/")) && path.contains("/user/icon/")
        }

        fun isMoodle(url: String): Boolean {
            val parsed = url.toHttpUrlOrNull() ?: return false
            return parsed.scheme == "https" && parsed.host.equals(SITE_HOST, ignoreCase = true)
        }

        fun isMoodleSignInPage(url: String): Boolean {
            val parsed = url.toHttpUrlOrNull() ?: return false
            if (!parsed.host.equals(SITE_HOST, ignoreCase = true)) return false
            val path = parsed.encodedPath.lowercase()
            return path.startsWith("/login/") && !path.startsWith("/login/logout.php")
        }

        fun isMoodleLogout(url: String): Boolean {
            val parsed = url.toHttpUrlOrNull() ?: return false
            if (parsed.host.trimEnd('.').lowercase() != SITE_HOST) return false
            return listOf("/login/logout.php", "/auth/oidc/logout.php").any { rule ->
                val actual = parsed.pathSegments.filter(String::isNotEmpty).map { it.substringBefore(';').lowercase() }
                val expected = rule.split('/').filter(String::isNotEmpty)
                actual.take(expected.size) == expected
            }
        }

        fun isSchoolLogout(url: String): Boolean {
            val parsed = url.toHttpUrlOrNull() ?: return false
            val host = parsed.host.trimEnd('.').lowercase()
            if (host != SCHOOL_DOMAIN && !host.endsWith(".$SCHOOL_DOMAIN")) return false
            if (host == SITE_HOST.lowercase()) return false
            val routed = parsed.pathSegments.map(::routeName)
            if (routed.any { it == END_SESSION || it.isNotEmpty() && SCHOOL_LOGOUT_WORDS.any(it::endsWith) }) return true
            return parsed.queryParameterNames.any { name ->
                name.lowercase() in ACTION_PARAMETERS && parsed.queryParameterValues(name).any { letters(it.orEmpty()) in SCHOOL_LOGOUT_WORDS }
            }
        }

        private fun routeName(segment: String): String {
            val path = segment.substringBefore(';')
            val dot = path.lastIndexOf('.')
            if (dot > 0 && path.substring(dot + 1).lowercase() !in SCRIPT_EXTENSIONS) return ""
            return letters(if (dot > 0) path.substring(0, dot) else path)
        }

        private fun letters(text: String): String = text.lowercase().filter(Char::isLetter)

        private const val SCHOOL_DOMAIN = "ntust.edu.tw"
        private const val END_SESSION = "endsession"
        private val SCHOOL_LOGOUT_WORDS = listOf("logout", "logoff", "signout")
        private val SCRIPT_EXTENSIONS = listOf("aspx", "asp", "ashx", "php", "jsp", "jspx", "do", "action", "cgi", "pl", "cfm", "html", "htm", "shtml")
        private val ACTION_PARAMETERS = listOf("action", "act", "op", "cmd", "do", "mode", "method", "task", "func")

        fun allows(url: String): Boolean {
            val parsed = url.toHttpUrlOrNull() ?: return false
            if (parsed.scheme != "https" || parsed.port != 443) return false
            if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return false
            val host = parsed.host.lowercase()
            return host.endsWith(".ntust.edu.tw")
        }

        fun moodleDeepLink(moodleUrl: String): String {
            val path = moodleUrl.substringAfter("moodle2.ntust.edu.tw")
            return "moodlemobile://https://moodle2.ntust.edu.tw?redirect=$path"
        }

        private val LOGOUT_TARGETS = listOf("/login/logout.php", "/auth/oidc/logout.php").flatMap { listOf(SITE + it, it) }
        val LOGOUT_SELECTOR = (LOGOUT_TARGETS.map { "a[href^=\"$it\"]" } + LOGOUT_TARGETS.map { "form[action^=\"$it\"]" }).joinToString(", ")
    }
}
