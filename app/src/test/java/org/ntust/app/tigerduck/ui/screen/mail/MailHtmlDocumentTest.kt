package org.ntust.app.tigerduck.ui.screen.mail

import org.ntust.app.tigerduck.mail.model.MailBody
import org.ntust.app.tigerduck.mail.listingUndrawn
import org.ntust.app.tigerduck.mail.MailLimits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.jsoup.Jsoup
import org.jsoup.select.Elements
import org.junit.Test
import org.ntust.app.tigerduck.mail.mime.TextCleaning
import org.ntust.app.tigerduck.mail.model.InlineImage
import org.ntust.app.tigerduck.mail.sanitize.HtmlSanitizer
import org.ntust.app.tigerduck.mail.sanitize.MailLink
import org.ntust.app.tigerduck.mail.sanitize.MailReadableHtml

class MailHtmlDocumentTest {
    private val png = InlineImage("image/png", byteArrayOf(1, 2, 3))
    private val dark = MailHtmlTheme(background = "#121212", foreground = "#e6e6e6", isDark = true)
    private val light = MailHtmlTheme(background = "#ffffff", foreground = "#1b1b1b", isDark = false)

    @Test
    fun `cid images come from fetched parts and unknown ones are dropped`() {
        val html = """<p><img src="cid:logo@x"><img src="cid:missing@x"></p>"""
        val out = MailHtmlDocument.inlineCids(html, mapOf("<logo@x>" to png))
        assertTrue(out.contains("""src="data:image/png;base64,AQID""""))
        assertFalse(out.contains("cid:"))
    }

    @Test
    fun `percent-encoded cids still match`() {
        val out = MailHtmlDocument.inlineCids("""<img src="cid:a%40b">""", mapOf("<a@b>" to png))
        assertEquals("""<img src="data:image/png;base64,AQID">""", out)
    }

    @Test
    fun `non-image parts never become data URIs`() {
        val out = MailHtmlDocument.inlineCids("""<img src="cid:a">""", mapOf("a" to InlineImage("text/html", "<script>".toByteArray())))
        assertEquals("""<img src="">""", out)
    }

    @Test
    fun `the CSP allows remote images only after the user asks`() {
        assertEquals("default-src 'none'; img-src data:; style-src 'unsafe-inline'", MailHtmlDocument.csp(false))
        val doc = MailHtmlDocument.build("<p>x</p>", emptyMap(), allowRemoteImages = true, theme = dark).html
        assertTrue(doc.contains("img-src data: https: http:"))
        assertTrue(doc.contains("<body><p>x</p></body>"))
    }

    // --- the page: edge to edge, no pinch zoom, the first line at its top (tigerduck-app#1047) -

    @Test
    fun `the page cannot be pinched wider than the screen`() {
        val head = Jsoup.parse(MailHtmlDocument.build("<p>x</p>", emptyMap(), false, dark).html).head()
        assertEquals(
            "width=device-width, initial-scale=1, maximum-scale=1, user-scalable=no",
            head.selectFirst("meta[name=viewport]")!!.attr("content"),
        )
    }

    @Test
    fun `a dark page is inset at its sides only, as the header is, with no shadow`() {
        val style = Jsoup.parse(MailHtmlDocument.build("<p>x</p>", emptyMap(), false, dark).html).selectFirst("style")!!.data()
        assertTrue(style, style.contains("body{padding:0 16px;font-family"))
        assertFalse(style, style.contains("box-shadow"))
    }

    @Test
    fun `a light page is inset all round, with a plain shadow inside its top and bottom edges`() {
        listOf(light, MailHtmlTheme.LIGHT).forEach { theme ->
            val style = Jsoup.parse(MailHtmlDocument.build("<p>x</p>", emptyMap(), false, theme).html).selectFirst("style")!!.data()
            assertTrue(style, style.contains("body{padding:16px;box-shadow:inset 0 12px 12px -12px rgba(0,0,0,.5),inset 0 -12px 12px -12px rgba(0,0,0,.5);"))
        }
    }

    @Test
    fun `the first line starts at the page's top`() {
        val style = Jsoup.parse(MailHtmlDocument.build("<p>x</p>", emptyMap(), false, dark).html).selectFirst("style")!!.data()
        assertTrue(style, style.contains("body :first-child:not(body :not(:first-child) *){margin-top:0!important}"))
        // The rule picks the chain of first children from the body down, and nothing past it.
        val mail = Jsoup.parse(
            """<div id="wrapper" style="margin-top:20px"><table><tr><td><p id="first">a</p><p id="second">b</p></td></tr></table></div>""" +
                """<blockquote id="quote"><p id="quoted">c</p></blockquote>""",
        )
        val chain = mail.select("body :first-child:not(body :not(:first-child) *)").map { it.id() }.filter { it.isNotEmpty() }
        assertEquals(listOf("wrapper", "first"), chain)
    }

    // --- theme: the page's own surface, and a sender's colors where they read ---------------

    @Test
    fun `dark theme colors reach the document`() {
        val html = MailHtmlDocument.build("<p>hi</p>", emptyMap(), false, dark).html
        assertTrue(html, html.contains("background:#121212"))
        assertTrue(html, html.contains("color:#e6e6e6"))
    }

    @Test
    fun `color-scheme follows the theme`() {
        assertTrue(MailHtmlDocument.build("<p>hi</p>", emptyMap(), false, dark).html.contains("color-scheme:dark"))
        assertTrue(MailHtmlDocument.build("<p>hi</p>", emptyMap(), false, light).html.contains("color-scheme:light"))
    }

    // The sanitizer keeps background-color and drops the background shorthand, so these use the
    // one a sanitized mail can carry.
    @Test
    fun `a sender's color that reads on its own background is left as sent`() {
        val body = """<p style="background-color: #ffeeaa; color: #003300">branded</p>"""
        val html = MailHtmlDocument.build(body, emptyMap(), false, dark).html
        assertTrue(html, html.contains("<body>$body</body>"))
    }

    @Test
    fun `a sender's color that does not read on the page is moved to 7 to 1`() {
        val body = """<p style="color: #003300">branded</p>"""
        val html = MailHtmlDocument.build(body, emptyMap(), false, dark).html
        assertTrue(html, html.contains("""<body><p style="color: #79ab75">branded</p></body>"""))
        val (moved, page) = listOf("#79ab75", "#121212").map { MailReadableHtml.parse(it, legacy = false)!! }
        assertTrue(MailReadableHtml.contrast(moved, page) >= MailReadableHtml.MINIMUM_CONTRAST)
    }

    @Test
    fun `white is no longer hardcoded`() {
        val html = MailHtmlDocument.build("<p>hi</p>", emptyMap(), false, dark).html
        assertFalse(html, html.contains("background:#fff;"))
    }

    @Test
    fun `view in light mode is white paper with black text in the light scheme`() {
        val html = MailHtmlDocument.build("<p>hi</p>", emptyMap(), false, MailHtmlTheme.LIGHT).html
        assertTrue(html, html.contains("color-scheme:light"))
        assertTrue(html, html.contains("background:#ffffff;color:#000000"))
    }

    // --- links: drawn in the color their contrast is judged in ------------------------------

    @Test
    fun `the page draws links in its theme's link color`() {
        val html = MailHtmlDocument.build("<p>hi</p>", emptyMap(), false, dark.copy(link = "#123456")).html
        assertTrue(html, html.contains("a[href]{color:#123456}"))
    }

    @Test
    fun `a page's links default to the colors Chromium draws them in, where those read`() {
        assertEquals("#9e9eff", dark.link)
        assertEquals("#0000ee", light.link)
        assertEquals("#0000ee", MailHtmlTheme.LIGHT.link)
        assertEquals("#0000ee", MailHtmlTheme(background = "#f2f2f7", foreground = "#1c1c1e", isDark = false).link)
    }

    @Test
    fun `on the app's dark surface a link is drawn in a color that reads at 7 to 1 there`() {
        // #9e9eff is 4.75:1 on the default dark theme's #3a3a3c.
        val surface = MailHtmlTheme(background = "#3a3a3c", foreground = "#ffffff", isDark = true)
        val (link, page) = listOf(surface.link, "#3a3a3c").map { MailReadableHtml.parse(it, legacy = false)!! }
        assertTrue(surface.link, MailReadableHtml.contrast(link, page) >= MailReadableHtml.MINIMUM_CONTRAST)
        val html = MailHtmlDocument.build("""<p><a href="https://example.com">x</a></p>""", emptyMap(), false, surface).html
        assertTrue(html, html.contains("a[href]{color:${surface.link}}"))
        assertTrue(html, html.contains("""<a href="https://link.invalid/0">x</a>"""))
    }

    @Test
    fun `a link on the sender's white background is judged in the color the paper draws it in`() {
        // #0000ee reads on white at 9.4:1, so both links stay the paper's own blue.
        val body = """<table bgcolor="#ffffff"><tbody><tr><td><a href="https://example.com/a">Sign up</a></td></tr></tbody></table>""" +
            """<p><a href="https://example.com/b">Another</a></p>"""
        val html = MailHtmlDocument.build(body, emptyMap(), false, MailHtmlTheme.LIGHT).html
        assertTrue(html, html.contains("""<td><a href="https://link.invalid/0">Sign up</a></td>"""))
    }

    @Test
    fun `a link on a sender's background it does not read on is given a color that does`() {
        val body = """<table bgcolor="#333333"><tbody><tr><td><a href="https://example.com/a">Sign up</a></td></tr></tbody></table>"""
        val html = MailHtmlDocument.build(body, emptyMap(), false, dark).html
        val given = Regex("""<a href="https://link.invalid/0" style="color: (#[0-9a-f]{6})">""").find(html)?.groupValues?.get(1)
        assertTrue(html, given != null)
        val (link, cell) = listOf(given!!, "#333333").map { MailReadableHtml.parse(it, legacy = false)!! }
        assertTrue(MailReadableHtml.contrast(link, cell) >= MailReadableHtml.MINIMUM_CONTRAST)
    }

    // --- rewriteLinks: every <a href> becomes its index into the links it returns -------------

    @Test
    fun `rewriteLinks replaces every href with its document-order index and keeps none of the originals`() {
        val html = """<p><a href="https://a.example">A</a> <a href="https://b.example/x?y=1">B</a></p>"""
        val out = MailHtmlDocument.rewriteLinks(html)
        assertTrue(out.html.contains("""href="https://link.invalid/0""""))
        assertTrue(out.html.contains("""href="https://link.invalid/1""""))
        assertFalse(out.html.contains("a.example"))
        assertFalse(out.html.contains("b.example"))
        assertEquals(listOf(MailLink("A", "https://a.example"), MailLink("B", "https://b.example/x?y=1")), out.links)
    }

    @Test
    fun `rewriteLinks reindexes duplicate hrefs to their own separate indices`() {
        val html = """<p><a href="https://ntust.edu.tw">first</a> <a href="https://ntust.edu.tw">second</a></p>"""
        val out = MailHtmlDocument.rewriteLinks(html)
        assertTrue(out.html.contains("""href="https://link.invalid/0""""))
        assertTrue(out.html.contains("""href="https://link.invalid/1""""))
        assertFalse(out.html.contains("ntust.edu.tw"))
        assertEquals(listOf("first", "second"), out.links.map { it.text })
    }

    @Test
    fun `rewriteLinks leaves html with no links unchanged`() {
        assertEquals(LinkedHtml("<p>no links here</p>", emptyList()), MailHtmlDocument.rewriteLinks("<p>no links here</p>"))
    }

    @Test
    fun `build's document never contains an original href, only the synthetic form`() {
        val html = """<p><a href="https://evil.example/steal">click here</a></p>"""
        val doc = MailHtmlDocument.build(html, emptyMap(), allowRemoteImages = false, theme = dark)
        assertFalse(doc.html.contains("evil.example"))
        assertTrue(doc.html.contains("""href="https://link.invalid/0""""))
        assertEquals(listOf(MailLink("click here", "https://evil.example/steal")), doc.links)
    }

    // --- the link list and the anchors the WebView parses stay in lockstep -------------------

    // Trees the Cleaner builds but the HTML parser never would (a dropped element's children are
    // kept): parsing the sanitized markup again clones the <a> around "ntust.edu.tw".
    private val clonedAnchorMails = listOf(
        """<p><a href="https://a.example">A<marquee><p>ntust.edu.tw</p></marquee>C</a></p><a href="https://evil.example"></a>""",
        """<ul><li><a href="https://a.example">A<section><li>ntust.edu.tw</li></section>C</a></li></ul><a href="https://evil.example">e</a>""",
        """<ul><li><a href="https://a.example">A<details><li>ntust.edu.tw</li></details></a></li></ul><a href="https://evil.example">e</a>""",
        """<dl><dt><a href="https://a.example">A<marquee><dd>ntust.edu.tw</dd></marquee>C</a></dt></dl><a href="https://evil.example">e</a>""",
        """<p><a href="https://a.example">A<marquee><pre>ntust.edu.tw</pre></marquee>C</a></p><a href="https://evil.example">e</a>""",
        """<p><a href="https://a.example">A<marquee><div>ntust.edu.tw</div></marquee>C</a></p><a href="https://evil.example">e</a>""",
        """<p><a href="https://a.example">A<marquee><table><tr><td>ntust.edu.tw</td></tr></table></marquee>C</a></p><a href="https://evil.example">e</a>""",
    )

    /**
     * Parses [document] the way the WebView does and checks each anchor `n` against `links[n]`: the
     * synthetic href for `n`, its own text, and the href the anchor had in the tree the rewrite walked.
     * Links that were stripped instead must leave no tappable anchor at all.
     */
    private fun assertLockstep(context: String, walkedHtml: String, document: LinkedHtml) {
        val walked = Jsoup.parseBodyFragment(walkedHtml).select("a[href]")
        val loaded = Jsoup.parse(document.html).select("a[href]")
        if (document.links.isEmpty()) {
            assertTrue(context, loaded.isEmpty())
            return
        }
        assertEquals(context, walked.size, document.links.size)
        assertEquals(context, document.links.size, loaded.size)
        loaded.forEachIndexed { n, anchor ->
            assertEquals(context, "https://link.invalid/$n", anchor.attr("href"))
            assertEquals(context, TextCleaning.clean(anchor.text()), document.links[n].text)
            assertEquals(context, walked[n].attr("href"), document.links[n].href)
        }
    }

    @Test
    fun `every anchor the WebView parses maps to the list entry with its own text and href`() {
        for (mail in clonedAnchorMails) {
            val sanitized = HtmlSanitizer.sanitize(mail, allowRemoteImages = false)
            val document = MailHtmlDocument.build(sanitized.html, emptyMap(), allowRemoteImages = false, theme = dark)
            // None of these needs the fail-closed path: the rewrite's own tree is stable.
            assertTrue(mail, document.links.isNotEmpty())
            assertLockstep(mail, sanitized.html, document)
        }
    }

    @Test
    fun `the tapped clone of a link carries that link's href and its own text`() {
        val sanitized = HtmlSanitizer.sanitize(clonedAnchorMails.first(), allowRemoteImages = false)
        val document = MailHtmlDocument.rewriteLinks(sanitized.html)
        assertEquals(
            listOf(
                MailLink("A", "https://a.example"),
                MailLink("ntust.edu.tw", "https://a.example"),
                MailLink("C", "https://a.example"),
                MailLink("", "https://evil.example"),
            ),
            document.links,
        )
    }

    /**
     * A WebView whose parse finds one anchor fewer than the rewrite wrote. Since jsoup 1.24 keeps a
     * `<pre>`'s leading newline through a round trip, no mail the sanitizer passes is known to fall
     * out of lockstep (a fuzz of its tags found none), so this stands in for one that would.
     */
    private val dropsFirstAnchor: (String) -> Elements = { html ->
        Elements(Jsoup.parseBodyFragment(html).select("a[href]").drop(1))
    }

    @Test
    fun `anchors that do not survive the WebView's re-parse are stripped of every href`() {
        val mail = """<a href="https://a.example">y</a><a href="https://b.example">b</a>"""
        val sanitized = HtmlSanitizer.sanitize(mail, allowRemoteImages = false)
        val document = MailHtmlDocument.rewriteLinks(sanitized.html, dropsFirstAnchor)
        assertTrue(document.links.isEmpty())
        assertFalse(document.html.contains("href"))
        assertTrue(Jsoup.parseBodyFragment(document.html).select("a").isNotEmpty())
        assertLockstep(mail, sanitized.html, MailHtmlDocument.build(sanitized.html, dark, dropsFirstAnchor))
    }

    @Test
    fun `anchors the WebView reads with other text are stripped of every href, though as many`() {
        // The count alone agrees; the first anchor's text does not.
        val readsOtherText: (String) -> Elements = { html ->
            Jsoup.parseBodyFragment(html).select("a[href]").also { it.first()?.text("z") }
        }
        val mail = """<a href="https://a.example">y</a><a href="https://b.example">b</a>"""
        val sanitized = HtmlSanitizer.sanitize(mail, allowRemoteImages = false)
        val document = MailHtmlDocument.rewriteLinks(sanitized.html, readsOtherText)
        assertTrue(document.links.isEmpty())
        assertFalse(document.html.contains("href"))
    }

    @Test
    fun `links stripped of their hrefs are judged again as the text they become`() {
        // Judged as a link, the anchor's blue reads on its own white; stripped, it inherits the
        // div's white, on that same white.
        val mail = """<div style="background-color: #000000; color: #ffffff"><a href="https://a.example" style="background-color: #ffffff">y</a></div>"""
        val sanitized = HtmlSanitizer.sanitize(mail, allowRemoteImages = false)
        val document = MailHtmlDocument.build(sanitized.html, MailHtmlTheme.LIGHT, dropsFirstAnchor)
        assertTrue(document.links.isEmpty())
        val page = Jsoup.parse(document.html)
        assertTrue(document.html, page.select("[href]").isEmpty())
        val anchor = page.selectFirst("a")!!
        assertEquals("background-color: #ffffff; color: #595959", anchor.attr("style"))
    }

    @Test
    fun `text that reads like a target does not stop stripped links being judged again`() {
        val mail = """<div style="background-color: #000000; color: #ffffff"><a href="https://a.example" style="background-color: #ffffff">y href="z"</a></div>"""
        val sanitized = HtmlSanitizer.sanitize(mail, allowRemoteImages = false)
        val document = MailHtmlDocument.build(sanitized.html, MailHtmlTheme.LIGHT, dropsFirstAnchor)
        assertTrue(document.links.isEmpty())
        val anchor = Jsoup.parse(document.html).selectFirst("a")!!
        assertEquals("background-color: #ffffff; color: #595959", anchor.attr("style"))
    }

    @Test
    fun `links are rewritten after cid inlining, so the check covers the body the WebView gets`() {
        // inlineCids is a text substitution: a cid-looking text runs to the next quote and swallows
        // markup. Done after the rewrite, it would merge two checked anchors into one.
        val mail = """<a href="https://a.example">src="cid:x</a> <a href="https://evil.example">ntust.edu.tw</a>"""
        val sanitized = HtmlSanitizer.sanitize(mail, allowRemoteImages = false)
        val document = MailHtmlDocument.build(sanitized.html, emptyMap(), allowRemoteImages = false, theme = dark)
        assertLockstep(mail, MailHtmlDocument.inlineCids(sanitized.html, emptyMap()), document)
    }

    // --- what the page draws, and what stays an attachment -------------------------------------

    private fun drawn(html: String, vararg pictures: Pair<String, InlineImage>): MailBody =
        MailBody(html, null, emptyList(), mapOf(*pictures)).listingUndrawn(HtmlSanitizer.sanitize(html, allowRemoteImages = false).html)

    @Test
    fun `a picture is listed when the page does not draw it, and only then`() {
        val body = drawn(
            """<img src="cid:A%40X"><img src="cid:&lt;b&amp;c@x&gt;"><img src="cid:photo@x">""",
            "a@x" to png, "b&c@x" to png, "photo@x" to InlineImage("image/heic", ByteArray(3)), "other@x" to InlineImage("image/png", ByteArray(3), "4", "o.png"),
        )
        assertEquals(listOf("cid:photo@x" to "image.heic", "4" to "o.png"), body.attachments.map { it.partId to it.fileName })
        val page = MailHtmlDocument.inlineCids(body.html!!, body.inlineImages)
        assertEquals(2, Regex("src=\"data:image/png;base64,AQID\"").findAll(page).count())
    }

    @Test
    fun `with no HTML every picture is listed`() {
        assertEquals(1, MailBody(null, "hi", emptyList(), mapOf("a" to png)).listingUndrawn(null).attachments.size)
    }

    @Test
    fun `an address only written in the text draws nothing`() {
        assertEquals(1, drawn("""<p>src="cid:a"</p>""", "a" to png).attachments.size)
    }

    @Test
    fun `a picture named over and over is drawn only as far as the page's budget goes`() {
        val image = InlineImage("image/png", ByteArray(4 * 1024 * 1024))
        val html = """<img src="cid:a">""".repeat(50) + """<img src="cid:b">"""
        val page = MailHtmlDocument.inlineCids(html, mapOf("a" to image, "b" to image))
        assertTrue("${page.length}", page.length < MailLimits.INLINE_TOTAL_BYTES * 3 / 2)
        assertEquals("b, which there was no room for, is listed", listOf("cid:b"), drawn(html, "a" to image, "b" to image).attachments.map { it.partId })
    }
}
