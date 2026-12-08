@file:OptIn(ExperimentalCoroutinesApi::class)

package org.ntust.app.tigerduck.mail

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.ntust.app.tigerduck.mail.compose.MessageBuilder
import org.ntust.app.tigerduck.mail.imap.MailSession
import org.ntust.app.tigerduck.mail.imap.MailSessionFactory
import org.ntust.app.tigerduck.mail.index.InMemoryMailSearchIndex
import org.ntust.app.tigerduck.mail.index.RecordingIndexScheduler
import org.ntust.app.tigerduck.mail.smtp.MailSender
import org.ntust.app.tigerduck.mail.smtp.MailTransport
import org.ntust.app.tigerduck.mail.store.MailCache
import java.util.Collections

/**
 * Flag and Unflag (#860), the way read and unread go since #840: on the phone at once, queued for
 * the server and sent with the next connection, and shown over whatever the server says until then.
 * Only where the folder keeps `\Flagged`; the demo mailbox keeps every flag, on the phone alone.
 */
class MailFlagTest {
    @get:Rule val tmp = TemporaryFolder()

    private val appScope = testApplicationScope()

    @After
    fun stopTheAppScope() = appScope.cancelAndJoinBlocking()

    private val server = FakeMailServer()
    private val state = InMemoryMailStateStore()
    private val credentials = InMemoryCredentialStore()
    private val me = "b10000001@mail.ntust.edu.tw"

    /** No network while true: a new connection fails. */
    @Volatile private var offline = false

    private val sessions = MailSessionFactory { creds ->
        if (offline) throw MailError.Network()
        val session = server.factory().open(creds)
        // The probe of a connection held already fails too.
        object : MailSession by session {
            override fun noop() {
                if (offline) throw MailError.Network()
                session.noop()
            }
        }
    }

    private val cache by lazy { MailCache(tmp.root) }
    private val account by lazy {
        MailAccount(credentials, state, server.factory(), cache, FakeDemoGate(), schoolMailSite(), RecordingScheduler(), RecordingNotifier(), appScope)
    }
    private val repo by lazy {
        MailRepository(
            account, sessions, cache, state, MailSender(MessageBuilder(), MailTransport { _, _ -> }, pause = {}),
            MessageBuilder(), FakeDemoGate(), InMemoryMailSearchIndex(), RecordingIndexScheduler(), appScope, RecordingSeenScheduler(),
        )
    }

    private fun queued() = PendingSeenQueue(state).of(me)

    private fun flaggedOnServer(uid: Long, folder: String = "INBOX") = server.folders.getValue(folder).single { it.summary.uid == uid }.summary.flags.flagged

    private fun TestScope.changesOf(repo: MailRepository): List<MailChange> {
        val changes = Collections.synchronizedList(mutableListOf<MailChange>())
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { repo.changes.collect { changes += it } }
        return changes
    }

    @Test
    fun `offline, a flag changes the phone's copy and the lists at once, is queued, and goes out once the server is back`() = runTest {
        val uid = server.deliver("a")
        account.signIn("b10000001", "pw")
        val page = repo.loadPage("INBOX", null)
        val changes = changesOf(repo)
        offline = true

        repo.mark(account.signInNow, "INBOX", page.uidValidity, listOf(uid), MarkFlag.FLAGGED, on = true)
        runCurrent()
        repo.lastMarkSent()

        assertTrue(repo.cachedPage("INBOX")!!.messages.single().flags.flagged)
        assertFalse("the read state is another flag", repo.cachedPage("INBOX")!!.messages.single().flags.seen)
        assertEquals(listOf(MailChange.Flagged("INBOX", uid, true, account.signInNow)), changes.toList())
        assertEquals(listOf(PendingSeen(me, "INBOX", page.uidValidity, uid, on = true, flag = MarkFlag.FLAGGED)), queued())
        assertFalse(flaggedOnServer(uid))

        offline = false
        assertFalse("nothing left to try again", repo.sendPendingSeen())

        assertTrue(flaggedOnServer(uid))
        assertEquals(listOf(FakeMailServer.SeenStore("B10000001", "INBOX", listOf(uid), true)), server.flagStores.toList())
        assertTrue(server.seenStores.isEmpty())
        assertTrue(queued().isEmpty())
    }

    /** A refresh never flips a flag back before the server has it: the page read while it is queued shows it. */
    @Test
    fun `a page read from the server while a flag is still queued shows the flag`() = runTest {
        val uid = server.deliver("a")
        account.signIn("b10000001", "pw")
        val validity = repo.loadPage("INBOX", null).uidValidity
        server.onFetchPage = {
            server.onFetchPage = null
            runBlocking { repo.mark(account.signInNow, "INBOX", validity, listOf(uid), MarkFlag.FLAGGED, on = true) }
        }

        val page = repo.loadPage("INBOX", null)

        assertTrue(page.messages.single().flags.flagged)
        assertTrue(repo.cachedPage("INBOX")!!.messages.single().flags.flagged)
        repo.lastMarkSent()
        assertTrue(flaggedOnServer(uid))
    }

    @Test
    fun `an unflag of a mail flagged elsewhere goes out the same way`() = runTest {
        val uid = server.deliver("a")
        server.folders.getValue("INBOX").single().let { it.summary = it.summary.copy(flags = it.summary.flags.copy(flagged = true)) }
        account.signIn("b10000001", "pw")
        assertTrue(repo.loadPage("INBOX", null).messages.single().flags.flagged)

        repo.setFlagged("INBOX", uid, false)
        repo.lastMarkSent()

        assertFalse(flaggedOnServer(uid))
        assertFalse(repo.cachedPage("INBOX")!!.messages.single().flags.flagged)
    }

    @Test
    fun `whether a folder keeps Flagged is asked once per folder and sign-in`() = runTest {
        server.foldersWithoutFlagged += "寄件備份匣"
        account.signIn("b10000001", "pw")

        assertTrue(repo.storesFlagged("INBOX"))
        assertTrue(repo.storesFlagged("INBOX"))
        assertFalse(repo.storesFlagged("寄件備份匣"))
        assertEquals(2, server.storesFlaggedChecks)

        account.signIn("b10000001", "pw")
        assertTrue(repo.storesFlagged("INBOX"))
        assertEquals("a new sign-in asks again", 3, server.storesFlaggedChecks)
    }

    @Test
    fun `a folder that cannot be asked offline is not taken to keep the flag, and is asked again later`() = runTest {
        account.signIn("b10000001", "pw")
        offline = true
        try {
            repo.storesFlagged("INBOX")
            fail("an offline check answered")
        } catch (e: MailError.Network) {
            // Not known.
        }
        offline = false

        assertTrue(repo.storesFlagged("INBOX"))
    }

    /** The demo mailbox has no server: its flags live on the phone, and every folder keeps them. */
    @Test
    fun `the demo mailbox flags on the phone and opens no socket`() = runTest {
        account.signIn("B10000099", "demo")
        val changes = changesOf(repo)
        val uid = repo.loadPage("INBOX", null).messages.first().uid

        assertTrue(repo.storesFlagged("INBOX"))
        repo.setFlagged("INBOX", uid, true)

        runCurrent()

        assertTrue(repo.loadPage("INBOX", null).messages.first { it.uid == uid }.flags.flagged)
        assertEquals(listOf(MailChange.Flagged("INBOX", uid, true, account.signInNow)), changes.toList())
        assertEquals(0, server.opens)
    }
}
