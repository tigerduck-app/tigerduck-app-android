package org.ntust.app.tigerduck.mail.imap

import jakarta.mail.Session
import jakarta.mail.internet.MimeMessage
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.ntust.app.tigerduck.mail.MailEndpoint
import org.ntust.app.tigerduck.mail.MailError
import org.ntust.app.tigerduck.mail.MailServerConfig
import org.ntust.app.tigerduck.mail.MailTestServer
import org.ntust.app.tigerduck.mail.MailTransportSecurity
import org.ntust.app.tigerduck.mail.model.MailBody
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.Base64
import java.util.Properties
import kotlin.concurrent.thread

/**
 * A part that will not decode costs the mail that part alone, and is never taken for the network:
 * a picture of it is a file, its text is shown as far as it goes and listed as well. A connection
 * lost in the middle of a part is the network still.
 */
class DamagedMailPartsTest {
    @get:Rule val server = MailTestServer()

    /** One part exactly as it is sent: [content] is already in [encoding], or only claims to be. */
    private class Sent(val type: String, val encoding: String, val content: String, val headers: String = "")

    private fun deliver(vararg parts: Sent) {
        val eml = buildString {
            append("From: a@example.com\r\nTo: b10000001@mail.ntust.edu.tw\r\nSubject: s\r\nMIME-Version: 1.0\r\n")
            append("Content-Type: multipart/related; boundary=\"b1\"\r\n\r\n")
            for (part in parts) {
                append("--b1\r\nContent-Type: ${part.type}\r\n${part.headers}Content-Transfer-Encoding: ${part.encoding}\r\n\r\n")
                append(part.content).append("\r\n")
            }
            append("--b1--\r\n")
        }
        server.deliver(MimeMessage(Session.getInstance(Properties()), eml.byteInputStream()))
    }

    private fun <T> newest(config: MailServerConfig = server.config, block: (MailSession, Long) -> T): T =
        AngusMailSessionFactory(config).open(server.credentials).use { s -> block(s, s.fetchPage("INBOX", null, 10).messages.first().uid) }

    private fun body(vararg parts: Sent): MailBody {
        deliver(*parts)
        return newest { s, uid -> s.fetchBody("INBOX", uid) }
    }

    private fun base64(bytes: ByteArray) = Base64.getMimeEncoder().encodeToString(bytes)
    private fun base64(text: String) = base64(text.toByteArray())
    private fun picture(content: String, encoding: String = "base64", cid: String = "p@x", name: String = "p.png") =
        Sent("image/png; name=\"$name\"", encoding, content, "Content-ID: <$cid>\r\nContent-Disposition: inline\r\n")

    private val page = Sent("text/html; charset=UTF-8", "7bit", """<p>hello</p><img src="cid:p@x"><img src="cid:q@x">""")

    @Test
    fun `a picture that will not decode is a file, and the rest of the mail shows`() {
        val good = byteArrayOf(1, 2, 3)
        val cut = base64(ByteArray(40) { it.toByte() }).dropLast(3)
        for (damaged in listOf(
            picture(cut), picture("A=BC"), picture("not uuencoded", "uuencode"), picture("begin\r\n#``$#\r\n", "x-uuencode"), picture("AQID", "x-made-up"),
        )) {
            val body = body(page, damaged, picture(base64(good), cid = "q@x", name = "q.png"))
            val what = "${damaged.encoding}: ${damaged.content}"
            assertTrue(what, body.html!!.contains("hello"))
            assertEquals(what, listOf("p.png"), body.attachments.map { it.fileName })
            assertArrayEquals(what, good, body.inlineImages.getValue("q@x").bytes)
            assertEquals(what, setOf("q@x"), body.inlineImages.keys)
        }
    }

    @Test
    fun `base64 text cut short shows up to the cut, in whatever charset it was labeled, and is listed`() {
        val text = "親愛的同學您好，".repeat(400)
        // Cut within the last character as well as within a group of four.
        val cut = base64(text.toByteArray().copyOf(text.toByteArray().size - 2)).trimEnd('=').dropLast(1)
        for (type in listOf("text/plain; charset=UTF-8", "text/plain; charset=us-ascii", "text/plain")) {
            val body = body(Sent(type, "base64", cut), page)
            assertEquals(type, text.dropLast(1), body.plain!!.trimEnd('�'))
            assertTrue(type, body.html!!.contains("hello"))
            assertEquals(type, listOf("text/plain"), body.attachments.map { it.contentType })
        }
    }

    @Test
    fun `text with nothing to decode is listed alone, and the other text shows`() {
        val body = body(Sent("text/plain", "base64", "A"), Sent("text/html", "x-uue", "no begin line"), Sent("text/plain", "7bit", "still here"))

        assertEquals("still here", body.plain!!.trim())
        assertNull(body.html)
        assertEquals(listOf("text/plain", "text/html"), body.attachments.map { it.contentType })
    }

    @Test
    fun `uuencoded text without its end shows what came before`() {
        // "#:&DA" is "hi!", and the line after it is shorter than it says.
        val body = body(Sent("text/plain", "uuencode", "begin 644 a.txt\r\n#:&DA\r\n#:\r\n"), page)

        assertEquals("hi!", body.plain)
        assertEquals(listOf("text/plain"), body.attachments.map { it.contentType })
    }

    @Test
    fun `malformed quoted-printable and an unknown charset are still shown whole`() {
        val body = body(
            Sent("text/plain; charset=UTF-8", "quoted-printable", "100=ZZ =E4=BD=A0 end="),
            Sent("text/plain; charset=x-made-up", "base64", base64("同學")),
            Sent("text/plain; charset=\"", "7bit", "odd"),
        )

        for (shown in listOf("100=ZZ 你 end", "同學", "odd")) assertTrue("$shown in ${body.plain}", body.plain!!.contains(shown))
        assertTrue(body.attachments.isEmpty())
    }

    @Test
    fun `text under an unknown transfer encoding shows as it was sent, and is listed`() {
        val body = body(Sent("text/plain", "8-bits", "hello there"), page)

        assertEquals("hello there", body.plain!!.trim())
        assertEquals(listOf("text/plain"), body.attachments.map { it.contentType })
    }

    @Test
    fun `a mail that is one damaged part opens`() {
        val eml = "From: a@example.com\r\nSubject: s\r\nMIME-Version: 1.0\r\nContent-Type: text/plain\r\nContent-Transfer-Encoding: base64\r\n\r\naGVsbG8gd"
        server.deliver(MimeMessage(Session.getInstance(Properties()), eml.byteInputStream()))

        val body = newest { s, uid -> s.fetchBody("INBOX", uid) }

        assertEquals("hello ", body.plain)
        assertEquals(1, body.attachments.size)
    }

    @Test
    fun `a file that will not decode fails to download as damaged, not as the network or a busy server`() {
        fun file(encoding: String, content: String) = Sent("application/zip; name=\"a.zip\"", encoding, content)
        // The decoder's message quotes the characters around the damage.
        for (damaged in listOf(file("base64", "temporar="), file("uuencode", "begin\r\n"), file("x-made-up", "AQID"))) {
            deliver(page, damaged)
            val error = newest { s, uid -> runCatching { s.writeAttachment("INBOX", uid, "2", ByteArrayOutputStream(), null) }.exceptionOrNull() }
            assertTrue("${damaged.encoding}: $error", error is MailError.Protocol)
        }
    }

    @Test
    fun `a connection lost in the middle of a part is the network, for a picture, a text and a download`() {
        val long = ByteArray(60_000) { (it % 90 + 32).toByte() }
        for (encoding in listOf("base64", "uuencode", "quoted-printable", "x-made-up")) {
            deliver(page, picture(base64(long), encoding), Sent("text/plain", encoding, base64(long)))
            for (section in listOf("2", "3")) {
                CutConnection(server.config.imap.port, "[$section]<").use { line ->
                    val config = server.config.copy(imap = MailEndpoint("127.0.0.1", line.port, MailTransportSecurity.NONE))
                    val read = newest(config) { s, uid -> runCatching { s.fetchBody("INBOX", uid) } }
                    // A picture or file no decoder takes is refused before a byte of it is asked for.
                    if (encoding == "x-made-up" && section == "2") return@use
                    assertTrue("cut in $section, $encoding", line.cut)
                    assertTrue("$section, $encoding: $read", read.exceptionOrNull() is MailError.Network)
                }
            }
        }
        deliver(page, Sent("application/zip; name=\"a.zip\"", "base64", base64(long)))
        CutConnection(server.config.imap.port, "[2]<").use { line ->
            val config = server.config.copy(imap = MailEndpoint("127.0.0.1", line.port, MailTransportSecurity.NONE))
            val error = newest(config) { s, uid -> runCatching { s.writeAttachment("INBOX", uid, "2", ByteArrayOutputStream(), null) }.exceptionOrNull() }
            assertTrue("$error", error is MailError.Network)
        }
    }

    /** Passes one connection on to the test server at [target], and drops it partway through the answer to the first command naming [at]. */
    private class CutConnection(target: Int, private val at: String) : AutoCloseable {
        private val listening = ServerSocket(0)
        private val upstream = Socket("127.0.0.1", target)
        val port: Int get() = listening.localPort

        @Volatile var cut = false
            private set

        init {
            thread(isDaemon = true) {
                runCatching {
                    listening.accept().use { client ->
                        thread(isDaemon = true) { runCatching { answers(client) } }
                        val commands = client.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                        while (true) {
                            val line = commands.readLine() ?: break
                            if (at in line) cut = true
                            upstream.getOutputStream().run { write("$line\r\n".toByteArray(Charsets.ISO_8859_1)); flush() }
                        }
                    }
                }
            }
        }

        private fun answers(client: Socket) {
            val buffer = ByteArray(1_000)
            while (true) {
                val read = upstream.getInputStream().read(buffer)
                if (read < 0) return
                client.getOutputStream().run { write(buffer, 0, read); flush() }
                if (cut) return client.close()
            }
        }

        override fun close() {
            listening.close()
            upstream.close()
        }
    }
}
