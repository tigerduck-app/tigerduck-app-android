package org.ntust.app.tigerduck.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.nio.charset.Charset

/** Which bytes read as text and how they become rows: the iPhone's `TextFileTests` (tigerduck-app#1238). */
class TextFilesTest {

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
    private fun load(bytes: ByteArray, name: String, kind: ViewerKind, limit: Int = TextPreviews.LIMIT_BYTES) =
        TextFiles.load(ByteArrayInputStream(bytes), name, kind, limit)

    private fun rows(text: String) = TextRows.of(text).let { rows -> (0 until rows.size).map { rows.lineNumber(it) to rows.text(it) } }

    @Test
    fun `utf-8, utf-16 and big5 read as text, and a binary file does not`() {
        assertEquals("int main() {}\n", TextPreviews.decoded("int main() {}\n".toByteArray()))
        assertEquals("ok", TextPreviews.decoded(bytes(0xEF, 0xBB, 0xBF) + "ok".toByteArray()))
        assertEquals("期中考", TextPreviews.decoded(bytes(0xFF, 0xFE) + "期中考".toByteArray(Charsets.UTF_16LE)))
        assertEquals("期中考", TextPreviews.decoded(bytes(0xFE, 0xFF) + "期中考".toByteArray(Charsets.UTF_16BE)))
        assertEquals("課程", TextPreviews.decoded("課程".toByteArray(Charset.forName("Big5"))))
        assertNull(TextPreviews.decoded(bytes(0x7F, 0x45, 0x4C, 0x46, 0x02, 0x01, 0x01, 0x00)))
        assertNull(TextPreviews.decoded(bytes(0xFF, 0xFE, 0x01, 0x00, 0x02, 0x00, 0x03, 0x00)))
        assertNull(TextPreviews.decoded("café = 1; résumé = 2".toByteArray(Charsets.ISO_8859_1)))
        assertNull(TextPreviews.decoded(ByteArray(64) { (it % 8 + 1).toByte() }))
        assertEquals("", TextPreviews.decoded(ByteArray(0)))
    }

    @Test
    fun `a NUL past the part sampled for control characters still marks a binary file`() {
        assertNull(TextPreviews.decoded(ByteArray(20_000) { 'a'.code.toByte() } + 0))
    }

    @Test
    fun `a file past the limit shows its start, never half a character`() {
        val loaded = load("課".repeat(10).toByteArray(), "long.py", ViewerKind.CODE, limit = 7)!!

        assertEquals("課課", loaded.rows.text)
        assertTrue(loaded.truncated)
        assertFalse(load("課".toByteArray(), "long.py", ViewerKind.CODE, limit = 3)!!.truncated)
    }

    @Test
    fun `a megabyte is shown`() {
        assertEquals(1_000_000, TextPreviews.LIMIT_BYTES)
        val loaded = load(ByteArray(1_000_001) { 'a'.code.toByte() }, "a.txt", ViewerKind.TEXT)!!

        assertEquals(1_000_000, loaded.rows.text.length)
        assertEquals(500, loaded.rows.size)
        assertTrue(loaded.truncated)
    }

    @Test
    fun `windows and classic mac line breaks become rows`() {
        val rows = load("a\r\nb\rc".toByteArray(), "a.c", ViewerKind.CODE)!!.rows

        assertEquals(listOf(1, 2, 3), (0 until rows.size).map(rows::lineNumber))
        assertEquals("a\nb\nc", rows.text)
    }

    @Test
    fun `rows number each line once, and a line past the row limit continues unnumbered`() {
        val long = "a".repeat(TextRows.MAX_ROW + 5)

        assertEquals(2_000, TextRows.MAX_ROW)
        assertEquals(
            listOf(1 to "one", 2 to "", 3 to "a".repeat(TextRows.MAX_ROW), null to "aaaaa", 4 to "last"),
            rows("one\n\n$long\nlast"),
        )
        assertEquals(listOf(1 to "a", 2 to "b"), rows("a\nb\n"))
        assertEquals(listOf(1 to ""), rows(""))
        assertEquals(listOf(1 to "a".repeat(TextRows.MAX_ROW), 2 to "b"), rows("a".repeat(TextRows.MAX_ROW) + "\nb"))
    }

    @Test
    fun `a line with too many tabs for a row goes on in the next`() {
        val tabs = "\t".repeat(TextRows.MAX_TABS)

        assertEquals(listOf(1 to tabs, null to "\ta"), rows("$tabs\ta"))
        assertEquals(listOf(1 to tabs, 2 to "a"), rows("$tabs\na"))
    }

    @Test
    fun `a row never ends between a character's two halves`() {
        assertEquals(listOf(1 to "x".repeat(1_999), null to "🦆y"), rows("x".repeat(1_999) + "🦆y"))
    }

    @Test
    fun `the longest row and the one with the most chinese are both measured for the widest`() {
        // How wide 期 is beside a letter is the font's to say.
        assertEquals(setOf(0, 1), TextRows.of("abcdefg\n期中考試\nab").widest.toSet())
        assertTrue(1 in TextRows.of("abcdef\n\t\ta").widest)
        assertEquals(listOf(0), TextRows.of("").widest)
    }

    @Test
    fun `chinese is five thirds of a letter wide, and dashes, ellipses and boxes a letter`() {
        for (c in "期。，カ한Ａ") assertEquals("$c", 5, TextRows.thirdsOf(c))
        for (c in "aé—…─│“→") assertEquals("$c", 3, TextRows.thirdsOf(c))
        // An emoji's two halves are one character.
        assertEquals(5, "🦆".sumOf(TextRows::thirdsOf))
        assertEquals(1, TextRows.of("————\nabcde").widest.first())
    }

    /** 彧 leads with a byte Latin-1's accented letters use too: a guess for an unknown file, not for a known one. */
    @Test
    fun `text and source of rare big5 characters are read, not marked as bad`() {
        val rare = "荀彧".toByteArray(Charset.forName("Big5")).drop(2).toByteArray()
        assertEquals("彧", load(rare, "a.txt", ViewerKind.TEXT)!!.rows.text)
        assertEquals("// 彧", load("// ".toByteArray() + rare, "a.c", ViewerKind.CODE)!!.rows.text)
        assertNull(load(rare, "output", ViewerKind.TEXT_IF_READABLE))
    }

    @Test
    fun `plain big5 text with a NUL or control characters is still big5`() {
        val big5 = "課程大綱".toByteArray(Charset.forName("Big5"))

        assertEquals("課程大綱\u0000", load(big5 + 0, "a.txt", ViewerKind.TEXT)!!.rows.text)
        assertEquals("\u0001\u0002課程大綱", load(bytes(1, 2) + big5, "a.txt", ViewerKind.TEXT)!!.rows.text)
        assertEquals("\u0000課程大", load(bytes(0) + big5, "a.txt", ViewerKind.TEXT, limit = 8)!!.rows.text)
        assertNull(load(big5 + 0, "output", ViewerKind.TEXT_IF_READABLE))
    }

    @Test
    fun `code is highlighted up to its limit, and plain text never`() {
        val code = "return 1\n"
        assertTrue(load(code.toByteArray(), "a.py", ViewerKind.CODE)!!.spans.size > 0)
        assertEquals(0, load(code.toByteArray(), "a.txt", ViewerKind.TEXT)!!.spans.size)

        // Counted in bytes, as the iPhone counts: 34,000 characters of 3 bytes are past it.
        val long = "return 1 # " + "課".repeat(34_000)
        assertEquals(0, load(long.toByteArray(), "a.py", ViewerKind.CODE)!!.spans.size)
    }

    @Test
    fun `a file guessed to be text has to read as text, and one named as code may not be binary`() {
        val latin = "// café".toByteArray(Charsets.ISO_8859_1)
        val binary = bytes(0x47, 0x00, 0x11, 0x00)

        assertNull(load(latin, "output", ViewerKind.TEXT_IF_READABLE))
        assertNull(load(binary, "output", ViewerKind.TEXT_IF_READABLE))
        // An old source file's stray accent costs that letter, not the file.
        assertEquals("// caf�", load(latin, "a.c", ViewerKind.CODE)!!.rows.text)
        // A video's transport stream shares TypeScript's extension.
        assertNull(load(binary, "clip.ts", ViewerKind.CODE))
        // Sent or named as plain text, it is shown whatever it holds, as before.
        assertEquals("G\u0000\u0011\u0000", load(binary, "a.txt", ViewerKind.TEXT)!!.rows.text)
    }
}
