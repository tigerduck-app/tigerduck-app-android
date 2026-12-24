package org.ntust.app.tigerduck.mail.imap

import org.junit.After
import org.junit.Assert.assertEquals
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
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** An IMAP connection whose account leaves while it opens, against a hand-made server that keeps each command it reads. */
class AngusMailSessionAbandonedTest {

    private val server = ServerSocket(0)
    private val commands = CopyOnWriteArrayList<String>()
    @Volatile private var wanted = true

    @After
    fun tearDown() = server.close()

    private fun serve(onAccept: () -> Unit) = thread(isDaemon = true) {
        server.accept().use { socket ->
            onAccept()
            val input = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.US_ASCII))
            fun say(line: String) = socket.getOutputStream().run { write("$line\r\n".toByteArray()); flush() }
            say("* OK ready")
            while (true) {
                val (tag, command) = (input.readLine() ?: return@thread).split(' ', limit = 2)
                commands += command.substringBefore(' ').uppercase()
                if (command.equals("CAPABILITY", ignoreCase = true)) say("* CAPABILITY IMAP4rev1")
                say("$tag OK done")
            }
        }
    }

    private fun open() = AngusMailSessionFactory(
        MailServerConfig(
            domain = MailServerConfig.DOMAIN,
            imap = MailEndpoint("127.0.0.1", server.localPort, MailTransportSecurity.NONE),
            smtp = MailEndpoint("127.0.0.1", 1, MailTransportSecurity.NONE),
        ),
    ).open(MailCredentials("b00015999", "made-up-password")) { wanted }

    @Test
    fun `an open no longer wanted once the server is reached sends no login, and lets go of the connection`() {
        val serving = serve { wanted = false }

        val error = runCatching { open() }.exceptionOrNull()

        assertTrue("got $error", error is MailError.Abandoned)
        serving.join(5_000)
        assertTrue("the connection is closed", !serving.isAlive)
        assertTrue("$commands", commands.none { it == "LOGIN" || it == "AUTHENTICATE" })
    }

    @Test
    fun `an open still wanted logs in, and later commands ask no more`() {
        serve {}

        val session = open()
        wanted = false
        session.noop()

        assertEquals(1, commands.count { it == "LOGIN" })
        assertEquals(1, session.logins)
        session.close()
    }
}
