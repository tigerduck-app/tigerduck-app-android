package org.ntust.app.tigerduck.mail.imap

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.mail.MailCredentials
import org.ntust.app.tigerduck.mail.MailEndpoint
import org.ntust.app.tigerduck.mail.MailError
import org.ntust.app.tigerduck.mail.MailServerConfig
import org.ntust.app.tigerduck.mail.MailTransportSecurity
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import kotlin.concurrent.thread

/** What the factory keeps of its logins, against a hand-made server that answers each LOGIN as [onLogin] says. */
class MailLoginsTest {
    private val server = ServerSocket(0)

    /** The nth login's answer; null hangs up with none. */
    @Volatile private var onLogin: (Int) -> String? = { "OK done" }

    /** The commands, by their first word, that hang up in place of an answer; each once. */
    private val hangsUpOn = java.util.concurrent.CopyOnWriteArraySet<String>()
    @Volatile private var logins = 0

    private val serving = thread(isDaemon = true) {
        while (true) {
            val socket = runCatching { server.accept() }.getOrNull() ?: return@thread
            socket.use {
                val input = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.US_ASCII))
                fun say(line: String) = socket.getOutputStream().run { write("$line\r\n".toByteArray()); flush() }
                say("* OK ready")
                while (true) {
                    val (tag, command) = (input.readLine() ?: break).split(' ', limit = 2)
                    val word = command.substringBefore(' ').uppercase()
                    if (hangsUpOn.remove(word)) break
                    val answer = if (word == "LOGIN") onLogin(++logins) ?: break else "OK done"
                    if (word == "CAPABILITY") say("* CAPABILITY IMAP4rev1")
                    if (word == "SELECT" || word == "EXAMINE") listOf("* FLAGS ()", "* 0 EXISTS", "* 0 RECENT", "* OK [UIDVALIDITY 1] ok").forEach(::say)
                    say("$tag $answer")
                }
            }
        }
    }

    @After
    fun tearDown() {
        server.close()
        serving.join(5_000)
    }

    private val factory = AngusMailSessionFactory(
        MailServerConfig(
            domain = MailServerConfig.DOMAIN,
            imap = MailEndpoint("127.0.0.1", server.localPort, MailTransportSecurity.NONE),
            smtp = MailEndpoint("127.0.0.1", 1, MailTransportSecurity.NONE),
        ),
    )

    private fun open() = factory.open(MailCredentials("b00015999", "made-up-password"))

    @Test
    fun `a login whose answer is lost is remembered until one is accepted`() {
        onLogin = { null }
        assertTrue(runCatching { open() }.isFailure)
        assertTrue(factory.logins.lastWentUnanswered)

        onLogin = { "OK done" }
        open().close()
        assertFalse(factory.logins.lastWentUnanswered)
    }

    @Test
    fun `a refused password is an answer, and a connection lost before the login sent none`() {
        onLogin = { "NO LOGIN failure: permission denied" }
        assertTrue(runCatching { open() }.exceptionOrNull() is MailError.AuthFailed)
        assertFalse(factory.logins.lastWentUnanswered)

        val before = logins
        hangsUpOn += "CAPABILITY"
        runCatching { open() }
        assertEquals(before, logins)
        assertFalse(factory.logins.lastWentUnanswered)
    }

    /** The IMAP library logs in again by itself, for a command whose connection it found dead. */
    @Test
    fun `a login lost under an open session is remembered too`() {
        onLogin = { if (it == 1) "OK done" else null }
        val session = open()
        session.allUids("INBOX")
        hangsUpOn += "NOOP"
        runCatching { session.allUids("INBOX") }
        assertFalse("no login went out with the command that lost the connection", factory.logins.lastWentUnanswered)

        runCatching { session.allUids("INBOX") }

        assertEquals("the library opened no second connection", 2, logins)
        assertTrue(factory.logins.lastWentUnanswered)
        session.close()
    }
}
