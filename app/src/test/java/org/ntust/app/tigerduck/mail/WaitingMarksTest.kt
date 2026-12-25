@file:OptIn(ExperimentalCoroutinesApi::class)

package org.ntust.app.tigerduck.mail
import org.ntust.app.tigerduck.auth.session.SignOutReason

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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.ntust.app.tigerduck.mail.compose.MessageBuilder
import org.ntust.app.tigerduck.mail.compose.OutgoingMail
import org.ntust.app.tigerduck.mail.imap.MailLogins
import org.ntust.app.tigerduck.mail.imap.MailSession
import org.ntust.app.tigerduck.mail.imap.MailSessionFactory
import org.ntust.app.tigerduck.mail.index.InMemoryMailSearchIndex
import org.ntust.app.tigerduck.mail.index.RecordingIndexScheduler
import org.ntust.app.tigerduck.mail.model.MailAddress
import org.ntust.app.tigerduck.mail.model.MailSummary
import org.ntust.app.tigerduck.mail.smtp.MailSender
import org.ntust.app.tigerduck.mail.smtp.MailTransport
import org.ntust.app.tigerduck.mail.store.MailCache
import org.ntust.app.tigerduck.mail.sync.CheckOutcome
import org.ntust.app.tigerduck.mail.sync.CheckSource
import org.ntust.app.tigerduck.mail.sync.MailChecker
import java.util.Collections
import kotlin.concurrent.thread

/**
 * The marks that wait on the phone and the requests they go out before, as iOS #1271 has them: a
 * mark that fails never fails the request behind it, one the server refuses says so, and they go
 * with no mail page open too.
 */
class WaitingMarksTest {
    @get:Rule val tmp = TemporaryFolder()

    private val appScope = testApplicationScope()

    @After
    fun stopTheAppScope() = appScope.cancelAndJoinBlocking()

    private val server = FakeMailServer()
    private val state = InMemoryMailStateStore()
    private val notifier = RecordingNotifier()
    private val me = "b10000001@mail.ntust.edu.tw"

    /** No network while true: the repository's connections fail, and so does the probe of one held already. */
    @Volatile private var offline = false

    /** Set, every STORE fails with it, whichever connection it goes out on. */
    @Volatile private var storeError: MailError? = null

    /** Runs as a STORE goes out, before [storeError]. */
    @Volatile private var onStore: () -> Unit = {}

    /** Every connection's logins, as the app's one factory keeps them. */
    private val mailLogins = MailLogins()

    /** Set, a login reaches the server and its answer is lost. */
    @Volatile private var losesLogins = false

    /** The logins each session sent for connections of its own. */
    @Volatile private var furtherLogins = 0

    /** How many logins went out, the lost ones included. */
    @Volatile private var loginsSent = 0

    private fun factory(online: () -> Boolean, afterFetch: () -> Unit = {}) = object : MailSessionFactory {
        override val logins = mailLogins
        override fun open(credentials: MailCredentials) = connect(credentials, online, afterFetch)
    }

    private fun connect(creds: MailCredentials, online: () -> Boolean, afterFetch: () -> Unit): MailSession {
        if (!online()) throw MailError.Network()
        loginsSent++
        if (losesLogins) {
            mailLogins.lost()
            throw MailError.Network()
        }
        val session = server.factory().open(creds)
        mailLogins.accepted()
        return object : MailSession by session {
            override val logins get() = 1 + furtherLogins

            override fun noop() {
                if (!online()) throw MailError.Network()
                session.noop()
            }

            override fun setFlag(flag: MarkFlag, folder: String, uids: List<Long>, on: Boolean, uidValidity: Long?) {
                onStore()
                storeError?.let { throw it }
                session.setFlag(flag, folder, uids, on, uidValidity)
            }

            override fun fetchSince(folder: String, fromUid: Long): List<MailSummary> =
                session.fetchSince(folder, fromUid).also { afterFetch() }
        }
    }

    private val cache by lazy { MailCache(tmp.root) }
    private val account by lazy {
        MailAccount(InMemoryCredentialStore(), state, server.factory(), cache, FakeDemoGate(), schoolMailSite(), RecordingScheduler(), RecordingNotifier(), appScope)
    }

    /** Runs as a mail is handed to SMTP. */
    private var onSmtp: () -> Unit = {}

    private val repo by lazy {
        MailRepository(
            account, factory({ !offline }), cache, state, MailSender(MessageBuilder(), MailTransport { _, _ -> onSmtp() }, pause = {}),
            MessageBuilder(), FakeDemoGate(), InMemoryMailSearchIndex(), RecordingIndexScheduler(), appScope, RecordingSeenScheduler(),
        )
    }

    /** The background check, on connections of its own, online whatever [offline] says. */
    private fun checker(now: () -> Long = { 1_000_000L }, afterFetch: () -> Unit = {}) =
        MailChecker(account, state, factory({ true }, afterFetch), notifier, cache, { repo }) { now() }

    private fun queued() = PendingSeenQueue(state).of(me)

    private fun seenOnServer(uid: Long) = server.folders.getValue("INBOX").single { it.summary.uid == uid }.summary.flags.seen

    private fun TestScope.changesOf(repo: MailRepository): List<MailChange> {
        val changes = Collections.synchronizedList(mutableListOf<MailChange>())
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { repo.changes.collect { changes += it } }
        return changes
    }

    /** [uids] of the inbox read on the phone with no network, and so queued; the network is back after. */
    private suspend fun readOffline(vararg uids: Long) {
        val validity = repo.loadPage("INBOX", null).uidValidity
        offline = true
        repo.setSeen(account.signInNow, "INBOX", validity, uids.toList(), seen = true)
        repo.lastMarkSent()
        offline = false
        assertEquals(uids.size, queued().size)
    }

    /** Sends the queue on a connection of its own, as the check's or another process part's would. */
    private fun sendElsewhere() =
        PendingSeenQueue(state).sendOn(server.factory().open(MailCredentials("B10000001", "pw")), me, state.clears, PendingSeenDrops())

    @Test
    fun `a page still loads while the server is too busy to take the marks`() = runTest {
        val uid = server.deliver("a")
        account.signIn("b10000001", "pw")
        readOffline(uid)
        storeError = MailError.ServerBusy()

        val page = repo.loadPage("INBOX", null)

        assertTrue("the page shows the mark that waits", page.messages.single().flags.seen)
        assertEquals(1, queued().size)
        assertFalse(seenOnServer(uid))
        assertTrue("left for a later try", repo.sendPendingSeen())
    }

    /** The marks took the connection with them; the request behind them goes out on a fresh one, once. */
    @Test
    fun `a page still loads when the marks' own STORE cuts the connection`() = runTest {
        val uid = server.deliver("a")
        account.signIn("b10000001", "pw")
        readOffline(uid)
        storeError = MailError.Network()

        val page = repo.loadPage("INBOX", null)

        assertTrue(page.messages.single().flags.seen)
        assertEquals(1, queued().size)
    }

    /** Nothing waits behind a send of the marks alone: a connection it lost is not opened again. */
    @Test
    fun `a send of the marks alone that is cut off opens no second connection`() = runTest {
        val uid = server.deliver("a")
        account.signIn("b10000001", "pw")
        readOffline(uid)
        storeError = MailError.Network()
        val opens = server.opens

        assertTrue(repo.sendPendingSeen())

        assertEquals("one at most, in place of the one the lost network dropped", opens + 1, server.opens)
    }

    /**
     * The school may count a login whose answer was lost as a failed one: the marks alone are no
     * reason for a second (tigerduck-app#1287), nor for a run that tries again and again.
     */
    @Test
    fun `the marks alone log in no more after a login whose answer was lost, until one is accepted`() = runTest {
        val uid = server.deliver("a")
        account.signIn("b10000001", "pw")
        readOffline(uid)
        losesLogins = true
        val before = loginsSent

        assertFalse("no later try is asked for", repo.sendPendingSeen())
        assertEquals("its own login, lost", before + 1, loginsSent)
        assertFalse(repo.sendPendingSeen())
        assertEquals("a second login for the marks", before + 1, loginsSent)
        assertEquals(1, queued().size)

        // A page the student opens still logs in, and takes the marks along.
        losesLogins = false
        repo.loadPage("INBOX", null)
        assertEquals(before + 2, loginsSent)
        assertTrue(seenOnServer(uid))
        assertTrue(queued().isEmpty())
    }

    /** Its answer may be what was lost: a fresh connection for the request would send the password once more. */
    @Test
    fun `marks cut off once they had logged in again cost the request no further login`() = runTest {
        val uid = server.deliver("a")
        account.signIn("b10000001", "pw")
        val checker = checker()
        readOffline(uid)
        storeError = MailError.Network()
        onStore = { furtherLogins++ }
        val before = loginsSent

        assertTrue(checker.check(CheckSource.WORKER) is CheckOutcome.Failed)
        assertEquals("the check's first only", before + 1, loginsSent)
        assertTrue(runCatching { repo.loadPage("INBOX", null) }.exceptionOrNull() is MailError.Network)
        assertEquals("and the page's first", before + 2, loginsSent)
        assertEquals(1, queued().size)
    }

    @Test
    fun `a login another connection lost holds the marks back too`() = runTest {
        val uid = server.deliver("a")
        account.signIn("b10000001", "pw")
        val checker = checker()
        readOffline(uid)
        losesLogins = true
        assertTrue(checker.check(CheckSource.WORKER) is CheckOutcome.Failed)
        val before = loginsSent

        assertFalse(repo.sendPendingSeen())

        assertEquals(before, loginsSent)
        assertEquals(1, queued().size)
    }

    /** The answer never came because no login went out: the marks still go once the network is back. */
    @Test
    fun `a connection that never reached the server leaves the marks to a later try`() = runTest {
        val uid = server.deliver("a")
        account.signIn("b10000001", "pw")
        readOffline(uid)
        offline = true
        assertTrue(repo.sendPendingSeen())

        offline = false
        assertFalse(repo.sendPendingSeen())
        assertTrue(seenOnServer(uid))
    }

    /** With a connection already logged in, the marks need no login, whatever another's came to. */
    @Test
    fun `the marks go on a connection that is open, though another's login was lost`() = runTest {
        val uid = server.deliver("a")
        account.signIn("b10000001", "pw")
        val validity = repo.loadPage("INBOX", null).uidValidity
        mailLogins.lost()

        repo.setSeen(account.signInNow, "INBOX", validity, listOf(uid), seen = true)
        repo.lastMarkSent()

        assertTrue(seenOnServer(uid))
    }

    /**
     * A page read while its mark still waited, the mark going out on another connection before the
     * page is settled: the page is from before the STORE and must not undo it.
     */
    @Test
    fun `a page read before a waiting mark went out elsewhere shows the mark`() = runTest {
        val uid = server.deliver("a")
        account.signIn("b10000001", "pw")
        readOffline(uid)
        storeError = MailError.ServerBusy()
        repo.seenSync.onSettling = {
            repo.seenSync.onSettling = null
            sendElsewhere()
        }

        val page = repo.loadPage("INBOX", null)

        assertTrue(seenOnServer(uid))
        assertTrue(queued().isEmpty())
        assertTrue(page.messages.single().flags.seen)
        assertTrue(repo.cachedPage("INBOX")!!.messages.single().flags.seen)
    }

    /** A send that lands as its student is replaced keeps nothing of theirs for the reads under way. */
    @Test
    fun `a mark that lands as another student signs in is not kept past them`() = runTest {
        server.passwords["B10000002"] = "pw"
        val uid = server.deliver("a")
        account.signIn("b10000001", "pw")
        readOffline(uid)
        MarkLedger.reading {
            account.onLockWait = {
                account.onLockWait = null
                sendElsewhere()
            }

            account.signIn("b10000002", "pw")

            assertTrue(seenOnServer(uid))
            assertEquals(0, MarkLedger.size)
        }
    }

    @Test
    fun `a mark the server refuses is put back and told as refused`() = runTest {
        val uid = server.deliver("a")
        account.signIn("b10000001", "pw")
        readOffline(uid)
        val changes = changesOf(repo)
        server.refuseSeenAfter = 0

        repo.loadPage("INBOX", null)
        runCurrent()

        val signIn = account.signInNow
        assertEquals(listOf(MailChange.Seen("INBOX", uid, false, signIn), MailChange.Refused("INBOX", setOf(uid), signIn)), changes.toList())
    }

    @Test
    fun `a refused mark made again since says nothing of the refusal`() = runTest {
        val uid = server.deliver("a")
        account.signIn("b10000001", "pw")
        readOffline(uid)
        val validity = server.uidValidity
        val changes = changesOf(repo)
        server.refuseSeenAfter = 0
        server.onSetSeen = {
            // Refused, the student marking it again meanwhile; that mark the server takes.
            server.onSetSeen = { server.refuseSeenAfter = null }
            PendingSeenQueue(state).add(me, state.clears, "INBOX", validity, listOf(uid), on = false)
        }

        repo.loadPage("INBOX", null)
        runCurrent()

        assertTrue(changes.none { it is MailChange.Refused })
    }

    @Test
    fun `a mail goes out before the marks that wait`() = runTest {
        val uid = server.deliver("a")
        account.signIn("b10000001", "pw")
        readOffline(uid)
        var waiting = -1
        onSmtp = { waiting = queued().size }

        val from = MailAddress(null, me)
        repo.send(OutgoingMail(from, listOf(from), emptyList(), emptyList(), "hi", "there"), answered = null)

        assertEquals("still waiting as the mail went", 1, waiting)
        assertTrue("and gone with the sent copy", seenOnServer(uid))
    }

    /** The inbox is asked on, and what the phone read stays quiet, though the marks could not go. */
    @Test
    fun `a check whose marks cut the connection still checks, and does not notify a mail read here`() = runTest {
        account.signIn("b10000001", "pw")
        val checker = checker()
        val uid = server.deliver("read here")
        server.deliver("new")
        readOffline(uid)
        storeError = MailError.Network()

        assertEquals(CheckOutcome.NewMail(1), checker.check(CheckSource.WORKER))

        assertEquals(listOf("new"), notifier.posted.single().map { it.subject })
        assertEquals(1, queued().size)
    }

    @Test
    fun `a check does not wait for another connection sending the marks`() = runTest {
        account.signIn("b10000001", "pw")
        val checker = checker()
        val uid = server.deliver("read here")
        readOffline(uid)
        var outcome: CheckOutcome? = null
        server.onSetSeen = {
            server.onSetSeen = null
            // The other connection's STORE is out: the whole check runs meanwhile.
            val check = thread { outcome = runBlocking { checker.check(CheckSource.WORKER) } }
            check.join(10_000)
        }

        sendElsewhere()

        assertEquals(CheckOutcome.NewMail(0), outcome)
        assertTrue(notifier.posted.isEmpty())
    }

    /** The check read the mail unread, and the mark went out elsewhere before it judged what to notify. */
    @Test
    fun `a mail whose mark went out elsewhere after the check read it is not notified`() = runTest {
        account.signIn("b10000001", "pw")
        val checker = checker {
            storeError = null
            sendElsewhere()
        }
        val uid = server.deliver("read here")
        readOffline(uid)
        storeError = MailError.ServerBusy()

        assertEquals(CheckOutcome.NewMail(0), checker.check(CheckSource.WORKER))

        assertTrue(queued().isEmpty())
        assertTrue(notifier.posted.isEmpty())
    }

    /** The app opened: the marks go with the check, or without it where the check has nothing to do. */
    @Test
    fun `opening the app sends the marks with notifications off, and within a minute of the last check`() = runTest {
        account.signIn("b10000001", "pw")
        val checker = checker()
        val first = server.deliver("a")
        val second = server.deliver("b")
        readOffline(first)
        state.notificationsEnabled = false

        assertEquals(CheckOutcome.Disabled, checker.check(CheckSource.FOREGROUND))
        assertTrue(seenOnServer(first))

        state.notificationsEnabled = true
        checker.check(CheckSource.FOREGROUND)
        readOffline(second)
        assertEquals(CheckOutcome.Throttled, checker.check(CheckSource.FOREGROUND))
        assertTrue(seenOnServer(second))
    }

    @Test
    fun `opening the app after a refused password sends nothing`() = runTest {
        val uid = server.deliver("a")
        account.signIn("b10000001", "pw")
        readOffline(uid)
        account.onAuthFailure()
        val opens = server.opens

        assertEquals(CheckOutcome.Disabled, checker().check(CheckSource.FOREGROUND))

        assertEquals(opens, server.opens)
        assertEquals(1, queued().size)
    }

    /** Spec §7.4: the fresh connection a cut-off STORE costs is a login too. */
    @Test
    fun `marks cut off as another login is refused the password log in no more`() = runTest {
        val uid = server.deliver("a")
        account.signIn("b10000001", "pw")
        val checker = checker()
        readOffline(uid)
        storeError = MailError.Network()
        onStore = { account.onAuthFailure() }
        val opens = server.opens

        assertEquals(CheckOutcome.Disabled, checker.check(CheckSource.WORKER))
        assertEquals("the check's first only", opens + 1, server.opens)

        state.authFailed = false
        assertTrue(runCatching { repo.loadPage("INBOX", null) }.exceptionOrNull() is MailError.AuthFailed)
        assertEquals("and the page's first", opens + 2, server.opens)
        assertEquals(1, queued().size)
    }

    /** The request asks nothing of its own, as saving a draft does not: the account's sign-in stands for it. */
    @Test
    fun `marks cut off as the student signs out open no connection as them again`() = runTest {
        val uid = server.deliver("a")
        account.signIn("b10000001", "pw")
        readOffline(uid)
        storeError = MailError.Network()
        onStore = { account.signOut(SignOutReason.MAIL) }
        val opens = server.opens

        assertTrue(runCatching { repo.loadPage("INBOX", null) }.exceptionOrNull() is MailError.Abandoned)

        assertEquals("the page's first only", opens + 1, server.opens)
    }
}
