package org.ntust.app.tigerduck.mail.imap

import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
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
import org.ntust.app.tigerduck.mail.SessionHolder
import org.ntust.app.tigerduck.mail.WaitingMarks
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import kotlin.concurrent.thread

/** What the factory keeps of its logins, against a hand-made server that answers each LOGIN as [onLogin] says. */
class MailLoginsTest {
    private val server = ServerSocket(0)

    /** The nth login's answer; null hangs up with none, and [RESET] resets the connection. */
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
                    if (answer == RESET) {
                        socket.setSoLinger(true, 0)
                        break
                    }
                    if (word == "CAPABILITY") say("* CAPABILITY IMAP4rev1")
                    if (word == "STATUS") say("* STATUS INBOX (MESSAGES 0 UIDNEXT 1 UIDVALIDITY 1 UNSEEN 0)")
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

    /** [session] with its connection gone, so that its next command opens another, which logs in. */
    private fun loseConnection(session: MailSession) {
        session.allUids("INBOX")
        hangsUpOn += "NOOP"
        assertTrue(runCatching { session.allUids("INBOX") }.isFailure)
    }

    /** However the lost login comes back: Angus words a folder's connection and the store's apart, and may call either a closed folder. */
    @Test
    fun `a further login is lost however its connection ended, for a folder or the store`() {
        val commands = listOf<(MailSession) -> Unit>({ it.allUids("INBOX") }, { it.status("INBOX") }, { it.listFolders() }, { it.noop() })
        for (ending in listOf(null, RESET)) for ((index, command) in commands.withIndex()) {
            onLogin = { "OK done" }
            val session = open()
            loseConnection(session)
            assertFalse(factory.logins.lastWentUnanswered)
            onLogin = { ending }

            assertTrue(runCatching { command(session) }.isFailure)

            assertTrue("command $index, ending $ending", factory.logins.lastWentUnanswered)
            session.close()
        }
    }

    @Test
    fun `a session whose further login was lost sends the password no more`() {
        val session = open()
        loseConnection(session)
        onLogin = { null }
        runCatching { session.status("INBOX") }
        val sent = logins

        runCatching { session.status("INBOX") }
        runCatching { session.noop() }

        assertEquals(sent, logins)
        session.close()
    }

    @Test
    fun `a further login that is accepted clears the lost one`() {
        val session = open()
        loseConnection(session)
        factory.logins.lost()

        session.status("INBOX")

        assertFalse(factory.logins.lastWentUnanswered)
        session.close()
    }

    /** The probe of a connection held open can log in by itself, before the marks are asked about. */
    @Test
    fun `the marks alone do not log in through the probe of a held session`() = runTest {
        val holder = SessionHolder(factory, backgroundScope)
        val credentials = MailCredentials("b00015999", "made-up-password")
        holder.use(credentials) { loseConnection(it) }
        factory.logins.lost()
        val sent = logins

        val marks = runCatching { withContext(WaitingMarks.ONLY) { holder.use(credentials) { it.status("INBOX") } } }
        assertTrue("$marks", marks.exceptionOrNull() is MailError.LoginUnanswered)
        assertEquals(sent, logins)

        // A request of the student's logs in, once, and the marks may go again.
        holder.use(credentials) { it.status("INBOX") }
        assertEquals(sent + 1, logins)
        withContext(WaitingMarks.ONLY) { holder.use(credentials) { it.status("INBOX") } }
        holder.closeNow()
    }

    /** Another connection, the background check's, loses its login while the marks are on theirs. */
    @Test
    fun `the marks' own command does not log in either once a login is lost, and a request's does`() = runTest {
        val holder = SessionHolder(factory, backgroundScope)
        val credentials = MailCredentials("b00015999", "made-up-password")
        for (open in listOf(false, true)) {
            if (open) holder.use(credentials) { it.status("INBOX") }
            withContext(WaitingMarks.ONLY) {
                holder.use(credentials) {
                    loseConnection(it)
                    factory.logins.lost()
                    val sent = logins
                    runCatching { it.status("INBOX") }
                    assertEquals("held open before: $open", sent, logins)
                }
            }
            holder.use(credentials) {
                it.status("INBOX")
                loseConnection(it)
                factory.logins.lost()
                val sent = logins
                it.status("INBOX")
                assertEquals("the request's own", sent + 1, logins)
            }
            holder.closeNow()
        }
    }

    @Test
    fun `a login lost while the marks' connection opens keeps their password back`() = runTest {
        val late = object : MailSessionFactory by factory {
            override val logins = factory.logins
            override fun open(credentials: MailCredentials, stillWanted: () -> Boolean) =
                factory.open(credentials) { factory.logins.lost(); stillWanted() }
        }
        val holder = SessionHolder(late, backgroundScope)
        val credentials = MailCredentials("b00015999", "made-up-password")

        val marks = runCatching { withContext(WaitingMarks.ONLY) { holder.use(credentials) { it.noop() } } }
        assertTrue("$marks", marks.exceptionOrNull() is MailError.LoginUnanswered)
        assertEquals(0, logins)

        holder.use(credentials) { it.noop() }
        assertEquals(1, logins)
        holder.closeNow()
    }

    private companion object {
        const val RESET = "RESET"
    }
}
