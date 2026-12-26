package org.ntust.app.tigerduck.mail.smtp

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.ntust.app.tigerduck.mail.MailCredentials
import org.ntust.app.tigerduck.mail.MailEndpoint
import org.ntust.app.tigerduck.mail.MailError
import org.ntust.app.tigerduck.mail.MailServerConfig
import org.ntust.app.tigerduck.mail.MailTransportSecurity
import org.ntust.app.tigerduck.mail.compose.MessageBuilder
import org.ntust.app.tigerduck.mail.compose.OutgoingMail
import org.ntust.app.tigerduck.mail.model.MailAddress
import org.ntust.app.tigerduck.shared.RequestStop
import org.ntust.app.tigerduck.util.RequestStopRule
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.ServerSocket
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * How a send's SMTP sign-in reads the server's refusal, and that it posts the password once
 * (tigerduck-app-android#928, as the iPhone's tigerduck-app#1162). NTUST's Mail2000 offers AUTH
 * LOGIN only and answers a wrong password with `504 Authentication failed.` (captured 2026-12-16).
 * Against a hand-made SMTP server; each test compares every line the client sent from AUTH on, the
 * username and password lines included, so a second password line fails it.
 */
class AngusMailTransportAuthTest {

    @get:Rule val stop = RequestStopRule()

    private val server = ServerSocket(0)
    private val afterAuth = CopyOnWriteArrayList<String>()

    /** Runs as the server reads each command, before it answers it: a test ends the sign-in there. */
    @Volatile private var onLine: (String) -> Unit = {}
    @Volatile private var wanted = true

    @After
    fun tearDown() {
        server.close()
    }

    /**
     * Serves one session that offers [mechanisms] and answers the password with [reply], or hangs
     * up after it when [reply] is null. A PLAIN sign-in is answered with [reply] at once.
     */
    private fun serve(mechanisms: String, reply: String?) = thread(isDaemon = true) {
        server.accept().use { socket ->
            val input = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.US_ASCII))
            val output = OutputStreamWriter(socket.getOutputStream(), Charsets.US_ASCII)
            fun say(line: String) {
                output.write("$line\r\n")
                output.flush()
            }
            fun answer(): Boolean {
                if (reply == null) return false
                say(reply)
                return true
            }
            say("220 mail.example ESMTP")
            var authing = false
            while (true) {
                val line = input.readLine() ?: return@thread
                if (line.uppercase().startsWith("AUTH")) authing = true
                if (authing) afterAuth += line
                onLine(line.uppercase())
                when {
                    line.uppercase().startsWith("EHLO") -> {
                        say("250-mail.example")
                        say("250 AUTH $mechanisms")
                    }
                    line.uppercase() == "AUTH LOGIN" -> {
                        say("334 VXNlcm5hbWU6")
                        afterAuth += input.readLine() ?: return@thread
                        say("334 UGFzc3dvcmQ6")
                        afterAuth += input.readLine() ?: return@thread
                        if (!answer()) return@thread
                    }
                    line.uppercase().startsWith("AUTH PLAIN") -> if (!answer()) return@thread
                    line.uppercase().startsWith("QUIT") -> {
                        say("221 bye")
                        return@thread
                    }
                    else -> say("250 ok")
                }
            }
        }
    }

    private val credentials = MailCredentials(studentId = "b00015999", password = "made-up-password")

    private fun send(mechanisms: String, reply: String?): MailError? {
        val serving = serve(mechanisms, reply)
        val transport = AngusMailTransport(
            MailServerConfig(
                domain = MailServerConfig.DOMAIN,
                imap = MailEndpoint("127.0.0.1", 1, MailTransportSecurity.NONE),
                smtp = MailEndpoint("127.0.0.1", server.localPort, MailTransportSecurity.NONE),
            ),
        )
        val mail = OutgoingMail(
            from = MailAddress(null, credentials.address),
            to = listOf(MailAddress(null, "someone@example.com")),
            cc = emptyList(), bcc = emptyList(), subject = "hi", body = "body",
        )
        return try {
            transport.send(credentials, MessageBuilder().build(mail)) { wanted }
            null
        } catch (e: MailError) {
            e
        } finally {
            serving.join(5_000)
        }
    }

    private fun base64(text: String) = Base64.getEncoder().encodeToString(text.toByteArray())

    /** What AUTH LOGIN sends: the command, then the username and the password, once each. */
    private val oneLoginPost get() = listOf("AUTH LOGIN", base64(credentials.loginName), base64(credentials.password))

    @Test
    fun `a send no longer wanted once the server is reached gets no password`() {
        onLine = { if (it.startsWith("EHLO")) wanted = false }
        val error = send(mechanisms = "LOGIN", reply = "235 accepted")

        assertTrue("got $error", error is MailError.Abandoned)
        assertEquals(emptyList<String>(), afterAuth.toList())
    }

    @Test
    fun `a send no longer wanted once the password was taken hands over no message`() {
        onLine = { if (it.startsWith("AUTH")) wanted = false }
        val error = send(mechanisms = "LOGIN", reply = "235 accepted")

        assertTrue("got $error", error is MailError.Abandoned)
        assertEquals(oneLoginPost + "QUIT", afterAuth.toList())
    }

    @Test
    fun `Mail2000's 504 to the password is a wrong password, posted once`() {
        val error = send(mechanisms = "LOGIN", reply = "504 Authentication failed.")

        assertTrue("got $error", error is MailError.AuthFailed)
        assertEquals(oneLoginPost, afterAuth.toList())
    }

    @Test
    fun `a server that offers LOGIN and PLAIN gets the password once, by LOGIN, even refused`() {
        val error = send(mechanisms = "LOGIN PLAIN", reply = "535 5.7.8 Authentication credentials invalid")

        assertTrue("got $error", error is MailError.AuthFailed)
        assertEquals(oneLoginPost, afterAuth.toList())
    }

    @Test
    fun `a server that offers PLAIN alone gets it by PLAIN, once`() {
        val error = send(mechanisms = "PLAIN", reply = "535 5.7.8 Authentication credentials invalid")

        assertTrue("got $error", error is MailError.AuthFailed)
        assertEquals(1, afterAuth.size)
        assertTrue(afterAuth.single(), afterAuth.single().startsWith("AUTH PLAIN "))
    }

    @Test
    fun `a 4xx to the password is a busy server, not a wrong password`() {
        val error = send(mechanisms = "LOGIN", reply = "454 4.7.0 Temporary authentication failure")

        assertTrue("got $error", error is MailError.ServerBusy)
        assertEquals(oneLoginPost, afterAuth.toList())
    }

    @Test
    fun `a connection that drops after the password is a busy server, not a wrong password`() {
        val error = send(mechanisms = "LOGIN", reply = null)

        assertTrue("got $error", error is MailError.ServerBusy)
        assertEquals(oneLoginPost, afterAuth.toList())
    }

    @Test
    fun `a server offering no mechanism the app speaks is its set-up, no wrong password, and gets no password`() {
        val error = send(mechanisms = "CRAM-MD5", reply = "235 accepted")

        assertTrue("got $error", error is MailError.Protocol)
        assertEquals(emptyList<String>(), afterAuth.toList())
    }

    @Test
    fun `a stop that falls once the server is reached sends no password, and after it no message`() {
        onLine = { if (it.startsWith("EHLO")) RequestStop.set(true) }
        assertTrue(send(mechanisms = "LOGIN", reply = "235 accepted") is MailError.Network)
        assertEquals(emptyList<String>(), afterAuth.filter { it != "QUIT" })
    }

    @Test
    fun `nor a message when it falls as the password is taken`() {
        onLine = { if (it.startsWith("AUTH")) RequestStop.set(true) }
        assertTrue(send(mechanisms = "LOGIN", reply = "235 accepted") is MailError.Network)
        assertEquals(oneLoginPost + "QUIT", afterAuth.toList())
    }
}
