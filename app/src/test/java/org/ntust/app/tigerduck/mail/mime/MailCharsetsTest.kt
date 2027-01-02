package org.ntust.app.tigerduck.mail.mime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class MailCharsetsTest {
    private val big5 = charset("Big5")

    @Test
    fun `big5 labels decode as Big5-HKSCS`() {
        val bytes = "中文郵件".toByteArray(big5)
        for (label in listOf("big5", "BIG5", "big-5", "cn-big5", "x-x-big5", "\"big5\"")) {
            assertEquals(label, "中文郵件", MailCharsets.decode(bytes, label))
        }
        assertEquals("Big5-HKSCS", MailCharsets.resolve("big5")!!.name())
    }

    @Test
    fun `an HKSCS-only character survives a big5 label`() {
        // 0x8840 exists only in HKSCS; plain Big5 would turn it into U+FFFD.
        val decoded = MailCharsets.decode(byteArrayOf(0x88.toByte(), 0x40), "big5")
        assertEquals(1, decoded.length)
        assertFalse(decoded.contains('�'))
    }

    @Test
    fun `gb labels decode as GB18030`() {
        val bytes = "简体中文".toByteArray(charset("GB2312"))
        assertEquals("简体中文", MailCharsets.decode(bytes, "gb2312"))
        assertEquals("GB18030", MailCharsets.resolve("x-gbk")!!.name())
    }

    // Mail2000 often labels a part us-ascii and then writes UTF-8 into it. A lenient
    // US-ASCII decode would turn every non-ASCII byte into U+FFFD, so strict UTF-8 runs
    // before the lenient labeled decode (iOS Mail/Rules/MailCharset.swift:20-29).
    @Test
    fun `UTF-8 bytes under an ASCII label decode as UTF-8`() {
        for (label in listOf("us-ascii", "US-ASCII", "ascii", "\"us-ascii\"")) {
            for (text in listOf("親愛的同學您好", "hello 🎓 世界")) {
                assertEquals(label, text, MailCharsets.decode(text.toByteArray(Charsets.UTF_8), label))
            }
        }
    }

    @Test
    fun `a genuine Big5 body under a big5 label still decodes as Big5-HKSCS`() {
        assertEquals("親愛的同學您好", MailCharsets.decode("親愛的同學您好".toByteArray(big5), "big5"))
        assertEquals("課程公告", MailCharsets.decode("課程公告".toByteArray(big5), "Big5"))
    }

    @Test
    fun `bytes that fit neither the label nor UTF-8 decode leniently in the labeled charset`() {
        // A Big5 body with one stray lead byte at the end: strict Big5-HKSCS and strict
        // UTF-8 both fail, and the labeled charset keeps the Chinese text readable instead
        // of dropping to ISO-8859-1.
        val bytes = "課程公告".toByteArray(big5) + byteArrayOf(0xA4.toByte())
        val decoded = MailCharsets.decode(bytes, "big5")
        assertEquals("課程公告", decoded.take(4))
    }

    @Test
    fun `text cut inside a character is read in its own charset, without that character`() {
        for (label in listOf("utf-8", "us-ascii", null)) {
            assertEquals("課程公", MailCharsets.decode("課程公告".toByteArray().dropLast(1).toByteArray(), label, cut = true))
        }
        assertEquals("課程公", MailCharsets.decode("課程公告".toByteArray(big5).dropLast(1).toByteArray(), "big5", cut = true))
        // Only the end may be unfinished.
        assertEquals("課程公", MailCharsets.decode("課程公告".toByteArray(big5).dropLast(1).toByteArray(), null, cut = true))
    }

    @Test
    fun `unlabelled text tries UTF-8, then Big5-HKSCS, then ISO-8859-1`() {
        assertEquals("中文", MailCharsets.decode("中文".toByteArray(Charsets.UTF_8), null))
        assertEquals("中文", MailCharsets.decode("中文".toByteArray(big5), ""))
        val junk = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x80.toByte())
        assertEquals(3, MailCharsets.decode(junk, "x-unknown-charset").length)
    }
}
