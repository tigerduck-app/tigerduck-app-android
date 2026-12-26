package org.ntust.app.tigerduck.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.files.CodeToken.ADDED
import org.ntust.app.tigerduck.files.CodeToken.ATTRIBUTE
import org.ntust.app.tigerduck.files.CodeToken.COMMENT
import org.ntust.app.tigerduck.files.CodeToken.KEYWORD
import org.ntust.app.tigerduck.files.CodeToken.META
import org.ntust.app.tigerduck.files.CodeToken.NUMBER
import org.ntust.app.tigerduck.files.CodeToken.REMOVED
import org.ntust.app.tigerduck.files.CodeToken.STRING

class CodeHighlighterTest {

    private fun tokens(language: String, text: String): List<Pair<String, CodeToken>> {
        val spans = CodeHighlighter.highlight(text, language)
        return (0 until spans.size).map { text.substring(spans.start(it), spans.end(it)) to spans.token(it) }
    }

    @Test
    fun `c reads its directives, comments, strings, numbers and keywords`() {
        assertEquals(
            listOf(
                "#include" to META, "<stdio.h>" to STRING, "// \"hi\"" to COMMENT, "int" to KEYWORD, "\"a\\\"b\"" to STRING,
                "0x1F" to NUMBER, "/* return\n1 */" to COMMENT, "return" to KEYWORD, "1.5e-3" to NUMBER,
            ),
            tokens("c", "#include <stdio.h>\n// \"hi\"\nint x1 = f(\"a\\\"b\", 0x1F); /* return\n1 */ return 1.5e-3;"),
        )
    }

    @Test
    fun `a string left open ends with its line, and a block left open with the file`() {
        assertEquals(listOf("\"open" to STRING, "return" to KEYWORD), tokens("c", "\"open\nreturn"))
        assertEquals(listOf("/* open\nreturn" to COMMENT), tokens("c", "/* open\nreturn"))
        assertEquals(listOf("\"a\\" to STRING), tokens("c", "\"a\\"))
    }

    @Test
    fun `python's triple quotes span lines, and an annotation is marked`() {
        assertEquals(
            listOf("@cached" to META, "def" to KEYWORD, "\"\"\"doc # no\nmore\"\"\"" to STRING, "# yes" to COMMENT),
            tokens("python", "@cached\ndef f():\n  \"\"\"doc # no\nmore\"\"\" # yes"),
        )
    }

    @Test
    fun `an apostrophe that opens no string is left alone`() {
        assertEquals(listOf("% it's" to COMMENT, "'s'" to STRING), tokens("matlab", "b = a' + c.' + x(1)' ; % it's\nd = 's'").filter { it.second != NUMBER })
        assertEquals(listOf("fn" to KEYWORD, "str" to KEYWORD, "'a'" to STRING, "'\\n'" to STRING), tokens("rust", "fn f<'a>(x: &'a str) { 'a'; '\\n' }"))
        assertEquals(listOf("a" to ATTRIBUTE), tokens("yaml", "a: don't stop"))
        assertEquals(emptyList<Any>(), tokens("haskell", "x' y'"))
    }

    @Test
    fun `a hash inside a shell word is no comment`() {
        assertEquals(listOf("\$x" to ATTRIBUTE, "# c" to COMMENT), tokens("bash", "a#b \$x # c"))
    }

    @Test
    fun `nested comments close where the language says`() {
        assertEquals(listOf("/* a /* b */ c */" to COMMENT, "fn" to KEYWORD), tokens("rust", "/* a /* b */ c */ fn"))
        assertEquals(listOf("/* a /* b */" to COMMENT), tokens("java", "/* a /* b */ c */"))
        assertEquals(listOf("--[[ a\nb ]]" to COMMENT, "-- c" to COMMENT), tokens("lua", "--[[ a\nb ]]\n-- c"))
    }

    @Test
    fun `json and yaml keys stand apart from their values`() {
        assertEquals(
            listOf("\"a\"" to ATTRIBUTE, "\"b\"" to STRING, "\"c\"" to ATTRIBUTE, "true" to KEYWORD, "1" to NUMBER),
            tokens("json", "{\"a\": \"b\", \"c\" : [true, 1]}"),
        )
        assertEquals(
            listOf("name" to ATTRIBUTE, "- " to null, "key" to ATTRIBUTE, "'v'" to STRING, "# c" to COMMENT).filter { it.second != null },
            tokens("yaml", "name: x\n- key: 'v' # c"),
        )
    }

    @Test
    fun `xml marks tags, attributes and comments, and shows a script as text`() {
        assertEquals(
            listOf(
                "<?xml version=\"1.0\"?>" to META, "<a" to KEYWORD, "href" to ATTRIBUTE, "\"x>y\"" to STRING, ">" to KEYWORD,
                "<!-- <b> -->" to COMMENT, "</a>" to KEYWORD,
            ),
            tokens("xml", "<?xml version=\"1.0\"?><a href=\"x>y\">t<!-- <b> --></a>"),
        )
    }

    @Test
    fun `a diff's lines are read whole`() {
        assertEquals(
            listOf("--- a" to META, "+++ b" to META, "@@ -1 +1 @@" to KEYWORD, "-old" to REMOVED, "+new" to ADDED),
            tokens("diff", "--- a\n+++ b\n@@ -1 +1 @@\n same\n-old\n+new\n"),
        )
    }

    @Test
    fun `sql keywords match in any case`() {
        assertEquals(listOf("Select" to KEYWORD, "FROM" to KEYWORD), tokens("sql", "Select a FROM b"))
    }

    @Test
    fun `spans stay in order, inside the text, for every language on hostile input`() {
        val pieces = listOf("/*", "\"\"\"", "'", "\"", "\\", "\n", "#", "<!--", "<a ", "{-", "%{", "--[[", "r#\"", "@", "$", "0x", "1e", "::", "期", "🦆", "`", "''", "(*", "+", "-")
        val random = java.util.Random(1238)
        repeat(20) {
            val text = buildString { repeat(400) { append(pieces[random.nextInt(pieces.size)]) } }
            for (language in SourceLanguages.all) {
                val spans = CodeHighlighter.highlight(text, language)
                var last = 0
                for (i in 0 until spans.size) {
                    assertTrue("$language: ${spans.start(i)} after $last", spans.start(i) >= last && spans.end(i) > spans.start(i))
                    last = spans.end(i)
                }
                assertTrue(last <= text.length)
            }
        }
    }

    @Test(timeout = 20_000)
    fun `a hundred kilobytes of openings never take longer than a pass`() {
        for (language in SourceLanguages.all) {
            for (piece in listOf("<!--", "<a b='", "/*", "\"", "'", "{-", "\" ", "a ", "[", "\\", "1")) {
                val _ = CodeHighlighter.highlight(piece.repeat(100_000 / piece.length), language)
            }
        }
    }

    @Test
    fun `the spans of a row are the ones that touch it, cut to it`() {
        val text = "/* a\nb */ int"
        val spans = CodeHighlighter.highlight(text, "c")

        fun within(start: Int, end: Int) = buildList { spans.within(start, end) { s, e, token -> add(Triple(s, e, token)) } }

        assertEquals(listOf(Triple(0, 4, COMMENT)), within(0, 4))
        assertEquals(listOf(Triple(0, 4, COMMENT), Triple(5, 8, KEYWORD)), within(5, 13))
        assertFalse(within(9, 10).isNotEmpty())
    }
}
