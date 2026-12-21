package org.ntust.app.tigerduck.network.moodle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Course page text as its page writes it; iOS `MoodlePageTextTests`. */
class MoodlePageMarkdownTest {

    private val site = MoodleSite.NTUST_ORIGIN

    private fun page(html: String) = MoodleHtmlText.markdown(html, site, MoodleHtmlText.Style.PAGE_TEXT)

    @Test
    fun `on the page an image of the site's files is inline without its key, and another site's image stays a link as it is`() {
        val markdown = page(
            """
            <p><img src="$site/tokenpluginfile.php/KEY123/37/mod_label/intro/map.png" alt="Map">
            <img src="https://images.example/track.png?ref=1" alt="Tracker"></p>
            """.trimIndent(),
        )

        assertTrue(markdown, markdown.contains("![Map]($site/pluginfile.php/37/mod_label/intro/map.png)"))
        assertTrue(markdown, markdown.contains("[Tracker](https://images.example/track.png?ref=1)"))
        assertFalse(markdown, markdown.contains("![Tracker]"))
        assertFalse(markdown, markdown.contains("KEY123"))
    }

    @Test
    fun `an image off the site's file paths, on another port or with a dot segment stays a link`() {
        for (src in listOf(
            "https://moodle2.ntust.edu.tw:8443/pluginfile.php/37/a.png",
            "$site/pluginfile.php/37/%2e%2e/a.png",
            "$site/user/pix.php/3/f1.png",
        )) {
            val markdown = page("""<p><img src="$src" alt="A"></p>""")

            assertFalse(markdown, markdown.contains("![A]"))
            assertTrue(markdown, markdown.startsWith("[A]("))
        }
    }

    @Test
    fun `an announcement keeps every image as a link`() {
        val markdown = MoodleHtmlText.markdown("""<p><img src="$site/pluginfile.php/37/mod_forum/post/1/map.png" alt="Map"></p>""", site)

        assertEquals("[Map]($site/pluginfile.php/37/mod_forum/post/1/map.png)", markdown)
    }

    @Test
    fun `a link of the site's loses its token on any page`() {
        val markdown = MoodleHtmlText.markdown("""<p><a href="$site/pluginfile.php/1/a.pdf?token=S&amp;forcedownload=1">a</a></p>""", site)

        assertEquals("[a]($site/pluginfile.php/1/a.pdf?forcedownload=1)", markdown)
    }

    @Test
    fun `on the page an embed becomes a link and a table becomes lines of its cells`() {
        val markdown = page(
            """
            <iframe src="https://www.youtube.com/embed/abc" title="Lecture 1"></iframe>
            <table><tr><th>Week</th><th>Topic</th></tr><tr><td>1</td><td>Intro</td></tr></table>
            """.trimIndent(),
        )

        assertEquals("[Lecture 1](https://www.youtube.com/embed/abc)\n\nWeek · Topic  \n1 · Intro", markdown)
    }

    @Test
    fun `an embed inside a table cell or a span is a link too`() {
        val markdown = page(
            """
            <table><tr><td>Week 1</td><td><iframe src="https://www.youtube.com/embed/abc" title="Lecture 1"></iframe></td></tr></table>
            <p>Form: <span><iframe src="https://forms.example/f"></iframe></span></p>
            """.trimIndent(),
        )

        assertEquals(
            "Week 1 · [Lecture 1](https://www.youtube.com/embed/abc)\n\nForm: [https://forms.example/f](https://forms.example/f)",
            markdown,
        )
    }

    @Test
    fun `an object without a source keeps its fallback content`() {
        val markdown = page(
            """
            <object type="application/pdf"><a href="https://example.com/notes.pdf">Download notes</a></object>
            <table><tr><td><object><a href="https://example.com/a.pdf">Slides</a></object></td></tr></table>
            """.trimIndent(),
        )

        assertEquals("[Download notes](https://example.com/notes.pdf)\n\n[Slides](https://example.com/a.pdf)", markdown)
    }

    @Test
    fun `a video's source element names its link`() {
        val markdown = page("""<video controls><source src="https://media.example/v.mp4" type="video/mp4"></video>""")

        assertEquals("[https://media.example/v.mp4](https://media.example/v.mp4)", markdown)
    }

    @Test
    fun `an image source is checked as written, before it is resolved`() {
        for (src in listOf("../pluginfile.php/37/a.png", "/pluginfile.php/37/x/../a.png", "../pluginfile.php/37/a%5Cb.png")) {
            val markdown = MoodleHtmlText.markdown("""<p><img src="$src" alt="A"></p>""", "$site/course/view.php", MoodleHtmlText.Style.PAGE_TEXT)

            assertFalse("$src: $markdown", markdown.contains("![A]"))
        }
        val clean = MoodleHtmlText.markdown("""<p><img src="/pluginfile.php/37/a.png" alt="A"></p>""", site, MoodleHtmlText.Style.PAGE_TEXT)
        assertTrue(clean, clean.contains("![A]($site/pluginfile.php/37/a.png)"))
    }

    @Test
    fun `a table's caption is its first line on the page, as its preview reads it first`() {
        val html = "<table><caption>Schedule</caption><tr><td>1</td><td>Intro</td></tr></table>"

        assertEquals("Schedule  \n1 · Intro", page(html))
        assertEquals("Schedule 1 Intro", MoodleHtmlText.plainText(html))
    }

    @Test
    fun `an audio on the page is a link to its source`() {
        assertEquals(
            "[https://a.example/a.mp3](https://a.example/a.mp3)",
            page("""<audio controls><source src="https://a.example/a.mp3"></audio>"""),
        )
    }

    @Test
    fun `a page image keeps its alt text alone, none when it has none`() {
        assertEquals("![]($site/pluginfile.php/37/a.png)", page("""<p><img src="$site/pluginfile.php/37/a.png"></p>"""))
        assertEquals("![Map]($site/pluginfile.php/37/a.png)", page("""<p><img src="$site/pluginfile.php/37/a.png" alt=" Map "></p>"""))
        val written = MoodlePageMarkdown.of("""<p><img src="$site/pluginfile.php/37/a.png" alt="Map [1]"></p>""")
        assertEquals("![Map \\[1\\]]($site/pluginfile.php/37/a.png#moodle-image-1)", written.markdown)
        assertEquals(mapOf("$site/pluginfile.php/37/a.png#moodle-image-1" to "Map [1]"), written.alts)
    }

    @Test
    fun `a cell's paragraphs and line breaks keep a space between them, the row on one line`() {
        assertEquals("a b · c d", page("<table><tr><td><p>a</p><p>b</p></td><td>c<br>d</td></tr></table>"))
    }

    @Test
    fun `a cell line never starts Markdown block syntax`() {
        val markdown = page(
            """
            <table><tr><td>1. Intro</td><td>x</td></tr><tr><td>- note</td></tr><tr><td><h2>Title</h2></td></tr>
            <tr><td><blockquote>q</blockquote></td></tr><tr><td><ul><li>one</li></ul></td></tr></table>
            """.trimIndent(),
        )

        // Read inline, as iOS reads a cell: a heading, a quote or a list in it is its text.
        assertEquals(listOf("1\\. Intro · x", "\\- note", "Title", "q", "one"), markdown.split("  \n"))
    }

    @Test
    fun `two images of one address keep their own alt text`() {
        val written = MoodlePageMarkdown.of("""<p><img src="$site/pluginfile.php/37/a.png#x" alt="Front"> <img src="$site/pluginfile.php/37/a.png" alt="Back"></p>""")
        val markdown = written.markdown

        assertTrue(markdown, markdown.contains("![Front]($site/pluginfile.php/37/a.png#moodle-image-1)"))
        assertTrue(markdown, markdown.contains("![Back]($site/pluginfile.php/37/a.png#moodle-image-2)"))
        assertEquals(listOf("Front", "Back"), written.alts.values.toList())
        assertEquals("$site/pluginfile.php/37/a.png", MoodlePageMarkdown.address("$site/pluginfile.php/37/a.png#moodle-image-2"))
    }

    @Test
    fun `a table writes its own rows alone, a nested table read inline in its cell`() {
        val html = "<table><tr><td>a<table><tr><td>b</td></tr><tr><td>c</td></tr></table></td></tr><tr><td>d</td></tr></table>"

        assertEquals("a b c  \nd", page(html))
    }

    @Test(timeout = 5_000)
    fun `tables nested 28 deep are read once each, fast`() {
        val html = "<table><tr><td>".repeat(28) + "x" + "</td></tr></table>".repeat(28)

        assertEquals("x", page(html))
    }

    @Test(timeout = 10_000)
    fun `HTML nested past the depth limit is read as its text, not recursed into`() {
        val spans = "<p>" + "<span>".repeat(5_000) + "deep" + "</span>".repeat(5_000) + "</p>"
        val divs = "<div>".repeat(5_000) + "deeper" + "</div>".repeat(5_000)

        assertEquals("deep", page(spans))
        assertEquals("deeper", page(divs))
        assertEquals("deep", MoodleHtmlText.plainText(spans))
    }

    @Test
    fun `writing the page's Markdown stops when its caller has gone`() {
        val failure = runCatching {
            MoodlePageMarkdown.of("<p>a</p><p>b</p>") { throw kotlinx.coroutines.CancellationException("left") }
        }.exceptionOrNull()

        assertTrue("$failure", failure is kotlinx.coroutines.CancellationException)
    }

    @Test
    fun `a bang right before a link or an embed stays text, never making an image of it`() {
        assertEquals("Look\\![notes](https://example.com/n)", page("""<p>Look!<a href="https://example.com/n">notes</a></p>"""))
        assertEquals(
            "Look\\![notes]($site/pluginfile.php/37/a.png)",
            page("""<p>Look!<a href="$site/pluginfile.php/37/a.png">notes</a></p>"""),
        )
        assertEquals("Watch\\![T](https://www.youtube.com/embed/a)", page("""<p>Watch!<span><iframe src="https://www.youtube.com/embed/a" title="T"></iframe></span></p>"""))
        assertEquals("Wow\\!", MoodleHtmlText.markdown("<p>Wow!</p>"))
    }

    @Test
    fun `a relative image after a bang is still checked as written`() {
        val markdown = MoodleHtmlText.markdown("""<p>Look!<img src="../pluginfile.php/37/a.png" alt="A"></p>""", "$site/course/view.php", MoodleHtmlText.Style.PAGE_TEXT)

        assertTrue(markdown, markdown.startsWith("Look\\![A]("))
        assertFalse(markdown, markdown.contains("![A]") && !markdown.contains("\\![A]"))
    }

    @Test
    fun `Markdown written as code on the page is left as it is, only real images are marked`() {
        val written = MoodlePageMarkdown.of(
            """<pre>![Map](/notes.png#example)</pre><p><code>![x](/y.png)</code> <img src="$site/pluginfile.php/37/a.png" alt="A"></p>""",
        )

        assertTrue(written.markdown, written.markdown.contains("![Map](/notes.png#example)"))
        assertEquals(1, Regex("moodle-image").findAll(written.markdown).count())
        assertEquals(listOf("A"), written.alts.values.toList())
    }

    @Test
    fun `an image inside a link is that link, named by its alt text or the Image label, and never loaded`() {
        val banner = MoodlePageMarkdown.of(
            """<p><a href="https://example.com/t"><img src="$site/pluginfile.php/37/a.png" alt="Banner"></a></p>""", imageLabel = "Image",
        )
        assertEquals("[Banner](https://example.com/t)", banner.markdown)
        assertTrue(banner.alts.isEmpty())

        assertEquals(
            "[Image](https://example.com/t)",
            MoodlePageMarkdown.of("""<p><a href="https://example.com/t"><img src="$site/pluginfile.php/37/a.png"></a></p>""", imageLabel = "Image").markdown,
        )
        assertEquals(
            "[See X](https://example.com/t)",
            MoodlePageMarkdown.of("""<p><a href="https://example.com/t">See <img src="https://images.example/x.png" alt="X"></a></p>""").markdown,
        )
        assertEquals("[map.png](https://example.com/t)", MoodleHtmlText.markdown("""<p><a href="https://example.com/t"><img src="$site/pluginfile.php/37/map.png"></a></p>"""))
    }

    @Test
    fun `a named anchor is no link, so its image is an image, or the link it was before`() {
        val anchor = """<p><a id="campus-map"><img src="/pluginfile.php/37/map.png" alt="Campus map"></a></p>"""

        // An announcement's, as on dev: a link to the image.
        assertEquals("[Campus map]($site/pluginfile.php/37/map.png)", MoodleHtmlText.markdown(anchor))
        // The page's: the site's image in its place.
        val written = MoodlePageMarkdown.of(anchor)
        assertEquals("![Campus map]($site/pluginfile.php/37/map.png#moodle-image-1)", written.markdown)
        assertEquals(listOf("Campus map"), written.alts.values.toList())
        // Another site's image is the link to it; an href that leads nowhere is no link either.
        assertEquals("[Tracker](https://images.example/t.png)", page("""<p><a name="t"><img src="https://images.example/t.png" alt="Tracker"></a></p>"""))
        assertEquals("[Tracker](https://images.example/t.png)", page("""<p><a href="javascript:void(0)"><img src="https://images.example/t.png" alt="Tracker"></a></p>"""))
    }

    @Test
    fun `a table inside a link keeps its cells apart in the link's text`() {
        val html = """<a href="https://example.com/t"><table><tr><td>Week 1</td><td>Intro</td></tr><tr><td>Week 2</td><td>Lab</td></tr></table></a>"""

        assertEquals("[Week 1 · Intro / Week 2 · Lab](https://example.com/t)", page(html))
    }
}
