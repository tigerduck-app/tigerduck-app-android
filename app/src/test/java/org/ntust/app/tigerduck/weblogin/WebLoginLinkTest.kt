package org.ntust.app.tigerduck.weblogin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.AppUrls

/**
 * A TigerDuck Web sign-in link, `<site>/WEBLOGIN#<code>`, as scanned or typed: as a class table's share
 * code is read off the share host, only what follows the host counts, the last path segment and the
 * fragment. The app never loads the link, so its host could take a code nowhere.
 */
class WebLoginLinkTest {
    // 43 base64url characters, as the backend's codes are, in both letter cases.
    private val code = "aB3_-xYz09QwErTyUiOpAsDfGhJkLzXcVbNm1234567"

    private fun read(text: String) = WebLoginLink.read(text)

    private fun codeOf(text: String) = (read(text) as WebLoginLink.Code).code.value

    @Test
    fun `a sign-in link gives its code as written`() {
        assertEquals(code, codeOf("https://web.tigerduck.app/WEBLOGIN#$code"))
        // As a scanner may hand it over, with the whitespace around it.
        assertEquals(code, codeOf("  https://web.tigerduck.app/WEBLOGIN#$code\n"))
    }

    @Test
    fun `the host and the path read in any letter case, and the code keeps its own`() {
        assertEquals(code, codeOf("HTTPS://WEB.TIGERDUCK.APP/WEBLOGIN#$code"))
        assertEquals(code, codeOf("https://Web.TigerDuck.app/WebLogin#$code"))
        assertEquals(code, codeOf("https://web.tigerduck.app/weblogin/#$code"))
        assertEquals(code, codeOf("web.tigerduck.app/weblogin#$code"))
    }

    @Test
    fun `a query a chat app tags on is dropped`() {
        assertEquals(code, codeOf("https://web.tigerduck.app/WEBLOGIN?fbclid=abc#$code"))
    }

    @Test
    fun `no fragment, an empty one or one no pairing has is an invalid code`() {
        assertEquals(WebLoginLink.Invalid, read("https://web.tigerduck.app/WEBLOGIN"))
        assertEquals(WebLoginLink.Invalid, read("https://web.tigerduck.app/WEBLOGIN#"))
        assertEquals(WebLoginLink.Invalid, read("https://web.tigerduck.app/WEBLOGIN#not a code"))
        assertEquals(WebLoginLink.Invalid, read("https://web.tigerduck.app/WEBLOGIN#" + "a".repeat(129)))
    }

    @Test
    fun `a sign-in link on any site reads the same, the local web's and the share host's included`() {
        for (link in listOf(
            "http://localhost:5173/WEBLOGIN#$code",
            "http://192.168.10.160:5173/WEBLOGIN#$code",
            "https://share.tigerduck.app/WEBLOGIN#$code",
            "https://example.com/a/WEBLOGIN#$code",
            "localhost:5173/weblogin/#$code",
            "http://[::1]:5173/WEBLOGIN#$code",
        )) {
            assertEquals(link, code, codeOf(link))
        }
    }

    @Test
    fun `another last segment, a share code or other text is not a sign-in link`() {
        assertNull(read("HTTPS://SHARE.TIGERDUCK.APP/CLASSTABLE/1ABCDEF"))
        assertNull(read("https://web.tigerduck.app/WEBLOGINX#$code"))
        assertNull(read("https://web.tigerduck.app/WEBLOGIN/more#$code"))
        assertNull(read("https://web.tigerduck.app/#$code"))
        assertNull(read("https://web.tigerduck.app#$code"))
        // Another scheme's link, or a path with no site, is no web page's.
        assertNull(read("tigerduck://share/WEBLOGIN#$code"))
        assertNull(read("ftp://example.com/WEBLOGIN#$code"))
        assertNull(read("/notes/WEBLOGIN#$code"))
        assertNull(read("./notes/WEBLOGIN#$code"))
        assertNull(read("data:text/plain,notes/WEBLOGIN#$code"))
        assertNull(read("[abc]/WEBLOGIN#$code"))
        assertNull(read("https://web.tigerduck.app@example.com/WEBLOGIN#$code"))
        // A word is no link: a stray QR code or typed word never shows an error.
        assertNull(read("WEBLOGIN#$code"))
        assertNull(read("weblogin"))
        assertNull(read("hello"))
        assertNull(read(""))
    }

    @Test
    fun `a share link of any type is one, and other text is not`() {
        assertTrue(WebLoginLink.isShareLink("HTTPS://SHARE.TIGERDUCK.APP/CLASSTABLE/1ABCDEF"))
        assertTrue(WebLoginLink.isShareLink("share.tigerduck.app/OTHER/x"))
        assertTrue(WebLoginLink.isShareLink("https://share.tigerduck.app:443/CLASSTABLE/1ABCDEF"))
        assertFalse(WebLoginLink.isShareLink("https://share.tigerduck.app.example.com/CLASSTABLE/1"))
        assertFalse(WebLoginLink.isShareLink("https://share.tigerduck.app:443@other.example/x"))
        assertFalse(WebLoginLink.isShareLink("https://example.com"))
    }

    @Test
    fun `the code is left out of every printed form`() {
        val link = read("https://web.tigerduck.app/WEBLOGIN#$code")!!
        assertFalse(link.toString().contains(code))
        assertFalse((link as WebLoginLink.Code).code.toString().contains(code))
        assertFalse(WebLoginRequest.Link(link).toString().contains(code))
    }
}
