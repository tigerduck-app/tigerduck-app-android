package org.ntust.app.tigerduck.mail.imap

import jakarta.mail.Session
import jakarta.mail.internet.MimeMessage
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.ntust.app.tigerduck.mail.MailLimits
import org.ntust.app.tigerduck.mail.MailTestServer
import org.ntust.app.tigerduck.mail.model.MailBody
import org.ntust.app.tigerduck.mail.model.MailSummary
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.Properties

/** What a mail's parts become: text, pictures its page draws, and attachments for all the rest, none left out. */
class MailBodyReaderTest {
    @get:Rule val server = MailTestServer()

    private class Sent(val type: String, val bytes: ByteArray, val headers: String = "")

    private fun picture(cid: String, type: String = "image/png", bytes: ByteArray = byteArrayOf(1, 2, 3), name: String? = null) =
        Sent(type + name?.let { "; name=\"$it\"" }.orEmpty(), bytes, "Content-ID: <$cid>\r\nContent-Disposition: inline\r\n")

    private fun <T> reading(vararg parts: Sent, block: (MailSession, MailSummary, MailBody) -> T): T {
        val eml = buildString {
            append("From: a@example.com\r\nTo: b10000001@mail.ntust.edu.tw\r\nSubject: s\r\nMIME-Version: 1.0\r\n")
            append("Content-Type: multipart/related; boundary=\"b1\"\r\n\r\n")
            for (part in parts) {
                append("--b1\r\nContent-Type: ${part.type}\r\n${part.headers}Content-Transfer-Encoding: base64\r\n\r\n")
                append(Base64.getMimeEncoder().encodeToString(part.bytes)).append("\r\n")
            }
            append("--b1--\r\n")
        }
        server.deliver(MimeMessage(Session.getInstance(Properties()), eml.byteInputStream()))
        return AngusMailSessionFactory(server.config).open(server.credentials).use { s ->
            val summary = s.fetchPage("INBOX", null, 10).messages.single()
            block(s, summary, s.fetchBody("INBOX", summary.uid))
        }
    }

    private fun html(text: String) = Sent("text/html; charset=UTF-8", text.toByteArray())
    private fun plain(text: String) = Sent("text/plain; charset=UTF-8", text.toByteArray())

    @Test
    fun `a picture of a mail with no HTML is an attachment, in the list too, and downloads`() {
        reading(plain("hi"), picture("p1@x", "image/jpeg", name = "IMG_1.jpg"), picture("p2@x")) { s, summary, body ->
            assertEquals(listOf("IMG_1.jpg", "image.png"), body.attachments.map { it.fileName })
            assertTrue(body.inlineImages.isEmpty())
            assertTrue(summary.hasAttachments)
            val out = ByteArrayOutputStream()
            s.writeAttachment("INBOX", summary.uid, body.attachments[0].partId, out, null)
            assertArrayEquals(byteArrayOf(1, 2, 3), out.toByteArray())
        }
    }

    @Test
    fun `only the pictures the HTML names, and the page can draw, are inline`() {
        reading(
            html("""<img src="CID:Logo%40X"><img src=" cid:&lt;two@x&gt;"><img src="cid:photo@x">"""),
            picture("logo@x", name = "logo.png"), picture("two@x", "image/gif", name = "two.gif"),
            picture("photo@x", "image/heic", name = "photo.heic"), picture("unnamed@x", name = "unnamed.png"),
        ) { _, summary, body ->
            assertEquals(setOf("logo@x", "two@x"), body.inlineImages.keys)
            assertEquals(listOf("photo.heic", "unnamed.png"), body.attachments.map { it.fileName })
            assertTrue(summary.hasAttachments)
        }
    }

    @Test
    fun `of two pictures under one Content-ID the second is an attachment`() {
        reading(html("""<img src="cid:a@x">"""), picture("a@x", name = "1.png"), picture("a@x", name = "2.png")) { _, _, body ->
            assertEquals(1, body.inlineImages.size)
            assertEquals(listOf("2.png"), body.attachments.map { it.fileName })
        }
    }

    @Test
    fun `pictures past the whole mail's budget stay attachments`() {
        val photos = (1..5).map { picture("p$it@x", "image/jpeg", ByteArray(3 * 1024 * 1024), "p$it.jpg") }
        reading(html(photos.indices.joinToString("") { """<img src="cid:p${it + 1}@x">""" }), *photos.toTypedArray()) { _, _, body ->
            val held = body.inlineImages.values.sumOf { it.bytes.size.toLong() }
            assertTrue("held $held", held in 1..MailLimits.INLINE_TOTAL_BYTES)
            assertTrue(body.inlineImages.values.all { it.bytes.size == 3 * 1024 * 1024 })
            assertEquals("three of 3 MiB fit in 10, however they were encoded", 3, body.inlineImages.size)
            assertEquals(listOf("p4.jpg", "p5.jpg"), body.attachments.map { it.fileName })
        }
    }

    @Test
    fun `text past the whole mail's budget stays an attachment`() {
        val part = "x".repeat(MailLimits.TEXT_PART_BYTES)
        reading(plain(part), plain(part), plain(part)) { _, _, body ->
            assertTrue(body.plain!!.length <= MailLimits.TEXT_TOTAL_BYTES + 10)
            assertEquals(1, body.attachments.size)
            assertEquals("text/plain", body.attachments.single().contentType)
        }
    }

    @Test
    fun `a text part cut short is an attachment as well, whole`() {
        reading(plain("x".repeat(MailLimits.TEXT_PART_BYTES + 1))) { _, _, body ->
            assertEquals(MailLimits.TEXT_PART_BYTES, body.plain!!.length)
            assertEquals(1, body.attachments.size)
        }
    }

    @Test
    fun `a picture kept by the version before, under its Content-ID alone, still downloads`() {
        reading(html("""<img src="cid:a@x">"""), picture("a@x")) { s, summary, body ->
            assertFalse(summary.hasAttachments)
            assertTrue(body.attachments.isEmpty())
            val out = ByteArrayOutputStream()
            s.writeAttachment("INBOX", summary.uid, "cid:a@x", out, null)
            assertArrayEquals(byteArrayOf(1, 2, 3), out.toByteArray())
        }
    }
}
