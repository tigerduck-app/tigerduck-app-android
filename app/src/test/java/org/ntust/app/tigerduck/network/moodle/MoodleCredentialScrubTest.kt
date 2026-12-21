package org.ntust.app.tigerduck.network.moodle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The vectors of iOS `MoodleCredentialScrubTests`, on NTUST's site. */
class MoodleCredentialScrubTest {

    private val site = MoodleSite.NTUST_ORIGIN

    @Test
    fun `a URL loses token and wstoken parameters, whatever their place or case, and keeps the rest`() {
        val cases = listOf(
            "$site/pluginfile.php/31/a.pdf?token=SECRET" to "$site/pluginfile.php/31/a.pdf",
            "$site/pluginfile.php/31/a.pdf?token=SECRET&forcedownload=1" to "$site/pluginfile.php/31/a.pdf?forcedownload=1",
            "$site/pluginfile.php/31/a.pdf?forcedownload=1&wstoken=SECRET" to "$site/pluginfile.php/31/a.pdf?forcedownload=1",
            "$site/pluginfile.php/31/a.pdf?TOKEN=SECRET#page=2" to "$site/pluginfile.php/31/a.pdf#page=2",
            "$site/pluginfile.php/31/a.pdf?%74oken=SECRET&a=1" to "$site/pluginfile.php/31/a.pdf?a=1",
        )
        for ((raw, expected) in cases) assertEquals(raw, expected, MoodleCredentialScrub.stripped(raw))
    }

    @Test
    fun `a URL loses a wstoken segment, and the access key moves its file under pluginfile php`() {
        val cases = listOf(
            "$site/pluginfile.php/wstoken/SECRET/31/a.png" to "$site/pluginfile.php/31/a.png",
            "$site/tokenpluginfile.php/KEY123/31/mod_label/intro/a.png?forcedownload=1" to
                "$site/pluginfile.php/31/mod_label/intro/a.png?forcedownload=1",
            "$site/%74okenpluginfile.php/KEY123/31/a.png" to "$site/pluginfile.php/31/a.png",
            "https://other.example/page?ref=1" to "https://other.example/page?ref=1",
            "https://forms.example/join?token=abc&wstoken=def" to "https://forms.example/join?token=abc&wstoken=def",
            "https://forms.example/tokenpluginfile.php/k/1" to "https://forms.example/tokenpluginfile.php/k/1",
            "https://MOODLE2.ntust.edu.tw./pluginfile.php/31/a.pdf?token=SECRET" to
                "https://MOODLE2.ntust.edu.tw./pluginfile.php/31/a.pdf",
            "/pluginfile.php/31/a.pdf?token=SECRET" to "/pluginfile.php/31/a.pdf",
        )
        for ((raw, expected) in cases) assertEquals(raw, expected, MoodleCredentialScrub.stripped(raw))
    }

    @Test
    fun `every URL loses its user information, another host's too`() {
        assertEquals("https://example.com/x", MoodleCredentialScrub.stripped("https://user:pw@example.com/x"))
        assertEquals("$site/pluginfile.php/1/a.pdf", MoodleCredentialScrub.stripped("https://u:p@moodle2.ntust.edu.tw/pluginfile.php/1/a.pdf?token=S"))
    }

    @Test
    fun `the string form drops token and wstoken after a question mark, an ampersand and its entity, wstoken segments and the access key`() {
        val cases = listOf(
            "a.pdf?token=S1&amp;forcedownload=1" to "a.pdf?forcedownload=1",
            "a.pdf?forcedownload=1&token=S1" to "a.pdf?forcedownload=1",
            "a.pdf?forcedownload=1&amp;wstoken=S1" to "a.pdf?forcedownload=1",
            "a.pdf?token=S1" to "a.pdf",
            "a.pdf?token=S1&wstoken=S2&x=1" to "a.pdf?x=1",
            "/pluginfile.php/wstoken/S1/31/a.png" to "/pluginfile.php/31/a.png",
            "/tokenpluginfile.php/KEY1/31/a.png" to "/pluginfile.php/31/a.png",
            "Read the notes, no token here" to "Read the notes, no token here",
        )
        for ((raw, expected) in cases) assertEquals(raw, expected, MoodleCredentialScrub.strippedText(raw))
    }

    @Test
    fun `HTML keeps no credential in a URL attribute, another attribute or text, entity-encoded names included`() {
        val raw = """
            <p>See <a href="$site/webservice/pluginfile.php/31/a.pdf?token=SECRET1&amp;forcedownload=1">notes</a>
            <img src="$site/tokenpluginfile.php/KEY123/31/mod_label/intro/a.png" alt="x?token=SECRET2">
            <a href="$site/pluginfile.php/31/b.pdf?&#116;oken=SECRET3">b</a> or ?wstoken=SECRET4 in text</p>
        """.trimIndent()

        val html = MoodleCredentialScrub.strippedHtml(raw)

        assertNotNull(html)
        for (secret in listOf("SECRET1", "SECRET2", "SECRET3", "SECRET4", "KEY123", "tokenpluginfile")) {
            assertFalse("$secret left in $html", html!!.contains(secret))
        }
        assertTrue(html!!.contains("$site/webservice/pluginfile.php/31/a.pdf?forcedownload=1"))
        assertTrue(html.contains("$site/pluginfile.php/31/mod_label/intro/a.png"))
    }

    @Test
    fun `a URL attribute that does not parse is scrubbed as text`() {
        val html = MoodleCredentialScrub.strippedHtml("""<a href="$site/a b.pdf?token=SECRET">a</a>""")

        assertFalse(html!!.contains("SECRET"))
    }

    @Test
    fun `only the site's origin or a relative URL is rewritten, another port or http of its host is not`() {
        val cases = listOf(
            "https://moodle2.ntust.edu.tw:8443/pluginfile.php/1/a.pdf?token=S",
            "http://moodle2.ntust.edu.tw/pluginfile.php/1/a.pdf?token=S",
        )
        for (raw in cases) assertEquals(raw, raw, MoodleCredentialScrub.stripped(raw))
        assertEquals(
            "https://moodle2.ntust.edu.tw:443/pluginfile.php/1/a.pdf",
            MoodleCredentialScrub.stripped("https://moodle2.ntust.edu.tw:443/pluginfile.php/1/a.pdf?token=S"),
        )
        assertEquals(
            "//moodle2.ntust.edu.tw/pluginfile.php/1/a.pdf",
            MoodleCredentialScrub.stripped("//moodle2.ntust.edu.tw/pluginfile.php/1/a.pdf?token=S"),
        )
    }

    @Test
    fun `a URL that does not parse loses its user information too, and another site's keeps its parameters`() {
        assertEquals(
            "$site/a b.pdf",
            MoodleCredentialScrub.stripped("https://user:pw@moodle2.ntust.edu.tw/a b.pdf?token=S"),
        )
        assertEquals(
            "https://forms.example/a b?token=abc",
            MoodleCredentialScrub.stripped("https://user:pw@forms.example/a b?token=abc"),
        )
        assertEquals("/a b.pdf", MoodleCredentialScrub.stripped("/a b.pdf?token=S"))
    }

    @Test
    fun `a malformed escape decodes the rest and keeps itself`() {
        assertEquals("95% complete token", MoodleCredentialScrub.lenientPercentDecoded("95% complete %74oken"))
        assertEquals("%zz \u00e9 %", MoodleCredentialScrub.lenientPercentDecoded("%zz %C3%A9 %"))
        assertEquals("a+b", MoodleCredentialScrub.lenientPercentDecoded("a+b"))
    }

    @Test
    fun `user information goes even where the host is not one java URI reads, and the site's host counts however it is written`() {
        assertEquals("https://%65xample.com/a", MoodleCredentialScrub.stripped("https://reader:pass@%65xample.com/a"))
        assertEquals(
            "https://%6Doodle2.ntust.edu.tw/pluginfile.php/1/a.pdf",
            MoodleCredentialScrub.stripped("https://%6Doodle2.ntust.edu.tw/pluginfile.php/1/a.pdf?token=S"),
        )
        assertEquals(
            "https://\uFF4Doodle2.ntust.edu.tw/pluginfile.php/1/a.pdf",
            MoodleCredentialScrub.stripped("https://\uFF4Doodle2.ntust.edu.tw/pluginfile.php/1/a.pdf?wstoken=S"),
        )
    }

    @Test
    fun `text keeps another site's parameters and loses the site's, relative and bare ones`() {
        val html = MoodleCredentialScrub.strippedHtml(
            """<p title="Form: https://forms.example/join?token=abc">Join https://forms.example/join?token=abc or
            $site/pluginfile.php/1/a.pdf?token=SITE1, /pluginfile.php/2/b.pdf?wstoken=REL2 or ?wstoken=BARE3</p>""",
        )!!

        assertEquals(2, Regex("https://forms.example/join\\?token=abc").findAll(html).count())
        for (secret in listOf("SITE1", "REL2", "BARE3")) assertFalse("$secret left in $html", html.contains(secret))
    }

    @Test
    fun `a token name escaped again and again, as deep as iOS decodes it, goes from the site's URLs and text`() {
        assertEquals("$site/pluginfile.php/31/a.pdf?a=1", MoodleCredentialScrub.stripped("$site/pluginfile.php/31/a.pdf?%2574oken=S1&a=1"))
        // `w` escaped three times: the name as written and three decodings, as iOS's decodedForms reads it.
        assertEquals("$site/pluginfile.php/31/a.pdf", MoodleCredentialScrub.stripped("$site/pluginfile.php/31/a.pdf?%252577stoken=S2"))
        assertEquals("$site/a b.pdf?x=1", MoodleCredentialScrub.stripped("$site/a b.pdf?%2574oken=S3&x=1"))
        val html = MoodleCredentialScrub.strippedHtml("""<p>Notes at /notes?%2574oken=S4&amp;x=1</p><a href="/x?%252574oken=S5">x</a>""")!!
        for (secret in listOf("S4", "S5")) assertFalse("$secret left in $html", html.contains(secret))
        assertEquals("https://forms.example/join?%2574oken=abc", MoodleCredentialScrub.stripped("https://forms.example/join?%2574oken=abc"))
    }

    @Test
    fun `a host a backslash ends is the one OkHttp and a browser read, never one past it`() {
        // OkHttp, Android's Uri and a browser end the authority at a backslash; java.net.URI rejects it.
        assertEquals("$site/@evil.example/", MoodleCredentialScrub.stripped("https://moodle2.ntust.edu.tw\\@evil.example/?token=S1"))
        assertEquals(
            "$site/@evil.example/pluginfile.php/1/a.pdf",
            MoodleCredentialScrub.stripped("https://moodle2.ntust.edu.tw\\@evil.example/tokenpluginfile.php/KEY2/1/a.pdf"),
        )
        // In text, a scheme-relative one too.
        val html = MoodleCredentialScrub.strippedHtml("""<p>see //moodle2.ntust.edu.tw\@evil.example/a?token=S3</p>""")!!
        assertFalse(html, html.contains("S3"))
        // Another site's, read the same way, keeps its parameters, written as a browser reads it.
        assertEquals("https://evil.example/?token=theirs", MoodleCredentialScrub.stripped("https://evil.example/?token=theirs"))
        assertEquals(
            "https://evil.example/@moodle2.ntust.edu.tw/?token=theirs",
            MoodleCredentialScrub.stripped("https://evil.example\\@moodle2.ntust.edu.tw/?token=theirs"),
        )
    }

    @Test
    fun `a path read past backslashes, raw or escaped, loses its wstoken and key, as a browser reads it`() {
        // OkHttp and a browser read a backslash in the path as a slash.
        assertEquals("$site/pluginfile.php/1/a.pdf", MoodleCredentialScrub.stripped("$site/pluginfile.php\\wstoken\\SECRET1/1/a.pdf"))
        assertEquals("$site/pluginfile.php/1/a.pdf", MoodleCredentialScrub.stripped("$site/tokenpluginfile.php\\KEY2\\1/a.pdf"))
        assertEquals("$site/pluginfile.php/1/a.pdf", MoodleCredentialScrub.stripped("$site\\tokenpluginfile.php\\KEY3\\1\\a.pdf"))
        assertEquals("$site/pluginfile.php/1/a.pdf", MoodleCredentialScrub.stripped("$site/pluginfile.php/wstoken\\SECRET4/1/a.pdf"))
        // An escaped backslash a server may decode, at any depth decodedForms reads, separates segments too.
        assertEquals("$site/pluginfile.php/1/a.pdf", MoodleCredentialScrub.stripped("$site/pluginfile.php%5Cwstoken%5cSECRET5/1/a.pdf"))
        assertEquals("$site/pluginfile.php%25255C1/a.pdf", MoodleCredentialScrub.stripped("$site/tokenpluginfile.php%255CKEY6%25255C1/a.pdf"))
        // A dot segment a browser resolves hides none either.
        assertEquals("$site/x/y", MoodleCredentialScrub.stripped("$site/x/wstoken/./SECRET7/y"))
        // In text, and in a URL nothing parses.
        val html = MoodleCredentialScrub.strippedHtml(
            """<p>/pluginfile.php\wstoken\SECRET8/1/a.png, \tokenpluginfile.php\KEY9\1\b.png and //moodle2.ntust.edu.tw/x\wstoken\SECRET10/y</p>""",
        )!!
        for (secret in listOf("SECRET8", "KEY9", "SECRET10")) assertFalse("$secret left in $html", html.contains(secret))
        // Another site's keeps its parameters, read as a browser reads it.
        assertEquals("https://example.com/a/b?token=theirs", MoodleCredentialScrub.stripped("https://example.com/a\\b?token=theirs"))
    }

    @Test
    fun `a wstoken or key path whose separator is escaped piece by piece goes, wherever a decoding parts it`() {
        // `%255%43` decodes to `%5C`, then to a backslash: the marker and its value part only then.
        assertEquals("$site/webservice/pluginfile.php/1/x/a.pdf", MoodleCredentialScrub.stripped("$site/webservice/pluginfile.php/1/x/wstoken%255%43SECRET1/a.pdf"))
        // `%25%35%63` decodes to `%5c`, then to a backslash.
        assertEquals("$site/pluginfile.php/1/a.pdf", MoodleCredentialScrub.stripped("$site/pluginfile.php/1/wstoken%25%35%63SECRET2/a.pdf"))
        // A slash escaped piece by piece parts them the same way, other text in the segment going with them.
        assertEquals("$site/pluginfile.php/1/a.pdf", MoodleCredentialScrub.stripped("$site/pluginfile.php/1/x%25%32%66wstoken%25%32%66SECRET3/a.pdf"))
        // The marker last in its segment, its value the next one.
        assertEquals("$site/pluginfile.php/1/a.pdf", MoodleCredentialScrub.stripped("$site/pluginfile.php/1/x%255%43wstoken/SECRET4/a.pdf"))
        // The access key's path.
        assertEquals("$site/pluginfile.php/a.pdf", MoodleCredentialScrub.stripped("$site/tokenpluginfile.php%255%43KEY5%255%431/a.pdf"))
        assertEquals("$site/pluginfile.php/1/a.pdf", MoodleCredentialScrub.stripped("$site/x%255%43tokenpluginfile.php/KEY6/1/a.pdf"))
    }

    @Test
    fun `a marker whose segment ends in a separator, or meets an empty one, takes the next real segment as its value`() {
        val ws = "$site/webservice/pluginfile.php"
        assertEquals("$ws/12/a.pdf", MoodleCredentialScrub.stripped("$ws/wstoken%2F/SECRET1/12/a.pdf"))
        assertEquals("$site/pluginfile.php/12/a.pdf", MoodleCredentialScrub.stripped("$site/tokenpluginfile.php%2F/KEY2/12/a.pdf"))
        assertEquals("$ws/12/a.pdf", MoodleCredentialScrub.stripped("$ws/wstoken%5C/SECRET3/12/a.pdf"))
        assertEquals("$ws/12/a.pdf", MoodleCredentialScrub.stripped("$ws/wstoken%255C/SECRET4/12/a.pdf"))
        assertEquals("$ws/12/a.pdf", MoodleCredentialScrub.stripped("$ws/wstoken%2F%2F/SECRET5/12/a.pdf"))
        assertEquals("$ws/12/a.pdf", MoodleCredentialScrub.stripped("$ws/wstoken//SECRET6/12/a.pdf"))
        assertEquals("$site/pluginfile.php/12/a.pdf", MoodleCredentialScrub.stripped("$site/tokenpluginfile.php%5C%5CKEY7/12/a.pdf"))
    }

    @Test(timeout = 2_000)
    fun `a run of 50,000 slashes or escaped slashes in a URL or a label scrubs in linear time`() {
        val slashes = "/".repeat(50_000)
        val escaped = "%2F".repeat(50_000)
        assertEquals("$site/a${slashes}b.pdf", MoodleCredentialScrub.stripped("$site/a${slashes}b.pdf"))
        assertEquals("$site/a$escaped/b.pdf", MoodleCredentialScrub.stripped("$site/a$escaped/b.pdf?token=S1"))
        assertEquals("$site/pluginfile.php/a.pdf", MoodleCredentialScrub.stripped("$site/pluginfile.php/wstoken${slashes}SECRET2/a.pdf"))
        val ampersands = "&amp;" + "amp;".repeat(50_000)
        val html = MoodleCredentialScrub.strippedHtml("<p>see ${slashes}x?token=S3 and /y$escaped?token=S4 and ?a=1${ampersands}token=S5</p>")!!
        for (secret in listOf("S3", "S4", "S5")) assertFalse(secret, html.contains(secret))
        assertTrue(html.contains(slashes) && html.contains(escaped))
        // A label of them reads as the Materials page reads one.
        assertTrue(MoodlePageTexts.decoded("<p>${slashes}wstoken${slashes}S6 $escaped</p>", null, visible = true, reportable = false)!!.text.isNotEmpty())
    }

    @Test
    fun `a URL that does not parse loses an escaped token name on the site`() {
        assertEquals("$site/a b.pdf?x=1", MoodleCredentialScrub.stripped("$site/a b.pdf?%74oken=S&x=1"))
        assertEquals("/a b.pdf#p", MoodleCredentialScrub.stripped("/a b.pdf?%77stoken=S#p"))
        assertEquals("https://forms.example/a b?%74oken=S", MoodleCredentialScrub.stripped("https://forms.example/a b?%74oken=S"))
    }

    @Test
    fun `user information with a space in it goes from a URL that does not parse`() {
        assertEquals("https://example.com/", MoodleCredentialScrub.stripped("https://alice:pa ss@example.com/"))
    }

    @Test
    fun `an https URL with no slashes, which a browser reads on the page's own origin, loses its token`() {
        assertEquals("https:webservice/pluginfile.php/1/a.pdf", MoodleCredentialScrub.stripped("https:webservice/pluginfile.php/1/a.pdf?token=T"))
        assertEquals("http:forms/x?token=T", MoodleCredentialScrub.stripped("http:forms/x?token=T"))
    }

    @Test
    fun `scheme-relative URLs in text and srcset lose user information, and the site's its token, another site's keeping it`() {
        val html = MoodleCredentialScrub.strippedHtml(
            """<p>see //user:pw@forms.example/a and //forms.example/join?token=x and //moodle2.ntust.edu.tw/pluginfile.php/1/a.pdf?token=S1</p>
            <img srcset="//user:pw@cdn.example/a.png 2x, /b.png?token=T2 1x" alt="">""",
        )!!

        for (secret in listOf("user:pw", "S1", "T2")) assertFalse("$secret left in $html", html.contains(secret))
        assertTrue(html, html.contains("//forms.example/join?token=x"))
        assertTrue(html, html.contains("//forms.example/a"))
    }

    @Test
    fun `a relative URL in text loses an escaped token name, and doubly escaped ampersands do not hide one`() {
        val html = MoodleCredentialScrub.strippedHtml(
            """<p>Notes at /notes?%74oken=T3&amp;x=1 and &amp;amp;amp;token=T5</p><a href="x?a=1&amp;amp;token=T4">x</a>""",
        )!!

        for (secret in listOf("T3", "T4", "T5")) assertFalse("$secret left in $html", html.contains(secret))
        assertTrue(html, html.contains("/notes?x=1"))
    }

    @Test
    fun `user information goes after any run of slashes or backslashes a browser skips`() {
        assertEquals("https:///forms.example/path", MoodleCredentialScrub.stripped("https:///reader:sample@forms.example/path"))
        assertEquals("https:////forms.example/path", MoodleCredentialScrub.stripped("https:////reader:sample@forms.example/path"))
        assertFalse(MoodleCredentialScrub.stripped("https:\\\\reader:sample@forms.example/path").contains("reader:sample"))
        val html = MoodleCredentialScrub.strippedHtml("<p>see https:///reader:sample@forms.example/path</p>")!!
        assertFalse(html, html.contains("reader:sample"))
    }

    @Test
    fun `a wstoken segment or a key path escaped again and again, as deep as iOS decodes it, goes from the site's URLs and text`() {
        assertEquals("$site/pluginfile.php/31/a.png", MoodleCredentialScrub.stripped("$site/pluginfile.php/%2577stoken/SECRETW2/31/a.png"))
        assertEquals("$site/pluginfile.php/31/a.png", MoodleCredentialScrub.stripped("$site/%2574okenpluginfile.php/KEY2/31/a.png"))
        // The `w` escaped three times: the segment as written and three decodings, as iOS's decodedForms reads it.
        assertEquals("$site/pluginfile.php/31/a.png", MoodleCredentialScrub.stripped("$site/pluginfile.php/%252577stoken/SECRETW3/31/a.png"))
        assertEquals("$site/pluginfile.php/31/a b.png", MoodleCredentialScrub.stripped("$site/%2574okenpluginfile.php/KEY4/31/a b.png"))
        val html = MoodleCredentialScrub.strippedHtml(
            "<p>/pluginfile.php/%2577stoken/SECRETW5/37/a.png and /%252574okenpluginfile.php/KEY6/37/b.png</p>",
        )!!
        for (secret in listOf("SECRETW5", "KEY6")) assertFalse("$secret left in $html", html.contains(secret))
        assertEquals(
            "https://forms.example/%2577stoken/x/1",
            MoodleCredentialScrub.stripped("https://forms.example/%2577stoken/x/1"),
        )
    }

    @Test
    fun `a relative path in text loses an escaped wstoken segment and an escaped key path`() {
        val html = MoodleCredentialScrub.strippedHtml(
            "<p>/pluginfile.php/%77stoken/SECRETW/37/a.png and /%74okenpluginfile.php/KEYX/37/b.png</p>",
        )!!

        for (secret in listOf("SECRETW", "KEYX")) assertFalse("$secret left in $html", html.contains(secret))
        assertTrue(html, html.contains("/pluginfile.php/37/a.png"))
        assertTrue(html, html.contains("/pluginfile.php/37/b.png"))
    }
}
