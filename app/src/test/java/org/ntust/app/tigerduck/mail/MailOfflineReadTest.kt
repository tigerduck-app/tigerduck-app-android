@file:OptIn(ExperimentalCoroutinesApi::class)

package org.ntust.app.tigerduck.mail

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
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
import org.ntust.app.tigerduck.auth.session.SignOutReason
import org.ntust.app.tigerduck.mail.compose.MessageBuilder
import org.ntust.app.tigerduck.mail.imap.MailSession
import org.ntust.app.tigerduck.mail.imap.MailSessionFactory
import org.ntust.app.tigerduck.mail.index.InMemoryMailSearchIndex
import org.ntust.app.tigerduck.mail.index.MailSearchIndex
import org.ntust.app.tigerduck.mail.index.RecordingIndexScheduler
import org.ntust.app.tigerduck.mail.model.MailFlags
import org.ntust.app.tigerduck.mail.model.MailSummary
import org.ntust.app.tigerduck.mail.smtp.MailSender
import org.ntust.app.tigerduck.mail.smtp.MailTransport
import org.ntust.app.tigerduck.mail.store.MailCache
import org.ntust.app.tigerduck.mail.sync.CheckOutcome
import org.ntust.app.tigerduck.mail.sync.CheckSource
import org.ntust.app.tigerduck.mail.sync.MailChecker
import org.ntust.app.tigerduck.shared.account.SignIn
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Read and unread with no network (#840), as Thunderbird for Android marks them: on the phone at
 * once, kept in a queue that outlives the app, sent before anything reads the server's flags, and
 * dropped where the server can no longer take it or the student has left.
 */
class MailOfflineReadTest {
    @get:Rule val tmp = TemporaryFolder()

    private val appScope = testApplicationScope()

    @After
    fun stopTheAppScope() = appScope.cancelAndJoinBlocking()

    private val server = FakeMailServer().apply { passwords["B10000002"] = "pw" }
    private val state = InMemoryMailStateStore()
    private val credentials = InMemoryCredentialStore()
    private val searchIndex = InMemoryMailSearchIndex()
    private val seenScheduler = RecordingSeenScheduler()
    private val me = "b10000001@mail.ntust.edu.tw"

    /** No network while true: a new connection fails, and so does the probe of one held already. */
    @Volatile private var offline = false

    /** Fires inside the repository's flag read, once the server has answered: a test acts during a read-back. */
    @Volatile private var onRefreshFlags: (() -> Unit)? = null

    private val sessions = MailSessionFactory { creds ->
        if (offline) throw MailError.Network()
        val session = server.factory().open(creds)
        object : MailSession by session {
            override fun noop() {
                if (offline) throw MailError.Network()
                session.noop()
            }

            override fun refreshFlags(folder: String, uids: List<Long>): Map<Long, MailFlags> =
                session.refreshFlags(folder, uids).also { onRefreshFlags?.invoke() }

            override fun allUids(folder: String): List<Long> = session.allUids(folder).also { onAllUids?.invoke() }

            override fun fetchByUids(folder: String, uids: List<Long>): List<MailSummary> =
                session.fetchByUids(folder, uids).also { onFetchByUids?.invoke() }
        }
    }

    /** Fires inside the repository's fetch of mail by UID, once the server has answered: a test acts while it is out. */
    @Volatile private var onFetchByUids: (() -> Unit)? = null

    /** Fires inside the repository's UID listing of a folder, once the server has answered: a test acts while a page is out. */
    @Volatile private var onAllUids: (() -> Unit)? = null

    /** Fires as the index's flags are written, with what is written, before it is: a test acts between a write's steps. */
    @Volatile private var onIndexFlags: ((Map<Long, MailFlags>) -> Unit)? = null

    /** Fires as mail leaves the index, with its UIDs, before it does: a test fails the write. */
    @Volatile private var onIndexRemove: ((Collection<Long>) -> Unit)? = null

    private val index = object : MailSearchIndex by searchIndex {
        override fun updateFlags(owner: String, folder: String, uidValidity: Long, flags: Map<Long, MailFlags>, stillCurrent: () -> Boolean) {
            onIndexFlags?.invoke(flags)
            searchIndex.updateFlags(owner, folder, uidValidity, flags, stillCurrent)
        }

        override fun remove(owner: String, folder: String, uidValidity: Long, uids: Collection<Long>, stillCurrent: () -> Boolean) {
            onIndexRemove?.invoke(uids)
            searchIndex.remove(owner, folder, uidValidity, uids, stillCurrent)
        }
    }

    /** One run of the app: its account and repository, over the phone's state, cache and index, which outlive it. */
    private inner class Phone {
        val cache = MailCache(tmp.root)
        val account = MailAccount(
            credentials, state, server.factory(), cache, FakeDemoGate(), schoolMailSite(), RecordingScheduler(), RecordingNotifier(), appScope,
            seenScheduler = seenScheduler,
        )
        val repo = MailRepository(
            account, sessions, cache, state, MailSender(MessageBuilder(), MailTransport { _, _ -> }, pause = {}),
            MessageBuilder(), FakeDemoGate(), index, RecordingIndexScheduler(), appScope, seenScheduler,
        )

        suspend fun signedIn(studentId: String = "b10000001"): MailRepository {
            account.signIn(studentId, "pw")
            return repo
        }

        fun indexed(uid: Long, folder: String = "INBOX"): MailSummary? =
            searchIndex.summaries(account.ownAddress!!.lowercase(), folder, server.uidValidity, listOf(uid))[uid]
    }

    private fun queued(owner: String = me) = PendingSeenQueue(state).of(owner)

    private fun seenOnServer(uid: Long, folder: String = "INBOX") = server.folders.getValue(folder).single { it.summary.uid == uid }.summary.flags.seen

    private fun TestScope.changesOf(repo: MailRepository): List<MailChange> {
        val changes = Collections.synchronizedList(mutableListOf<MailChange>())
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { repo.changes.collect { changes += it } }
        return changes
    }

    @Test
    fun `offline, a mark-read changes the phone's copy and the lists at once, and is queued`() = runTest {
        val uid = server.deliver("a")
        val phone = Phone()
        val repo = phone.signedIn()
        repo.updateSearchIndex()
        val page = repo.loadPage("INBOX", null)
        val changes = changesOf(repo)
        offline = true

        repo.setSeen(phone.account.signInNow, "INBOX", page.uidValidity, listOf(uid), seen = true)
        runCurrent()

        assertTrue(repo.cachedPage("INBOX")!!.messages.single().flags.seen)
        assertTrue(phone.indexed(uid)!!.flags.seen)
        assertEquals(listOf(MailChange.Seen("INBOX", uid, true, phone.account.signInNow)), changes.toList())
        assertFalse(seenOnServer(uid))
        assertEquals(listOf(PendingSeen(me, "INBOX", page.uidValidity, uid, true)), queued())
        // The run once the network is back asked for with the mark, and again as its send failed.
        repo.lastMarkSent()
        assertEquals(2, seenScheduler.requests)
    }

    @Test
    fun `once the server is back the queue goes out, and the server has the mail read`() = runTest {
        val uid = server.deliver("a")
        val repo = Phone().signedIn()
        repo.loadPage("INBOX", null)
        offline = true
        repo.setSeen("INBOX", uid, true)
        repo.lastMarkSent()

        offline = false
        assertFalse("nothing left to try again", repo.sendPendingSeen())

        assertTrue(seenOnServer(uid))
        assertEquals(listOf(FakeMailServer.SeenStore("B10000001", "INBOX", listOf(uid), true)), server.seenStores.toList())
        assertTrue(queued().isEmpty())
    }

    @Test
    fun `a refresh sends what is queued before it reads the server's flags`() = runTest {
        val uid = server.deliver("a")
        val repo = Phone().signedIn()
        repo.loadPage("INBOX", null)
        offline = true
        repo.setSeen("INBOX", uid, true)
        repo.lastMarkSent()
        offline = false
        val fetchesBefore = server.pageFetches.size
        var fetchesAtStore = -1
        server.onSetSeen = { fetchesAtStore = server.pageFetches.size }

        val page = repo.loadPage("INBOX", null)

        assertEquals("the STORE went before the page was read", fetchesBefore, fetchesAtStore)
        assertTrue(page.messages.single().flags.seen)
        assertTrue(seenOnServer(uid))
        assertTrue(queued().isEmpty())
    }

    @Test
    fun `a page read from the server while a change is still queued shows the change`() = runTest {
        val uid = server.deliver("a")
        val phone = Phone()
        val repo = phone.signedIn()
        val validity = repo.loadPage("INBOX", null).uidValidity
        // Marked read while the page is out, after what was queued before it went.
        server.onFetchPage = {
            server.onFetchPage = null
            runBlocking { repo.setSeen(phone.account.signInNow, "INBOX", validity, listOf(uid), seen = true) }
        }

        val page = repo.loadPage("INBOX", null)

        assertTrue(page.messages.single().flags.seen)
        assertTrue(repo.cachedPage("INBOX")!!.messages.single().flags.seen)
        repo.lastMarkSent()
        assertTrue(seenOnServer(uid))
    }

    @Test
    fun `older mail paged from the phone shows a change queued, whatever a download wrote over it`() = runTest {
        val uids = (1..60).map { server.deliver("m$it") }
        val phone = Phone()
        val repo = phone.signedIn()
        repo.updateSearchIndex()
        val newest = repo.loadPage("INBOX", null)
        offline = true
        repo.setSeen(phone.account.signInNow, "INBOX", newest.uidValidity, listOf(uids.first()), seen = true)
        // A download that read the server's flags before the change was made files them after it.
        searchIndex.updateFlags(me, "INBOX", newest.uidValidity, mapOf(uids.first() to MailFlags.NONE)) { true }

        val older = repo.loadPage("INBOX", newest.nextBeforeSeq)

        assertTrue(older.messages.single { it.uid == uids.first() }.flags.seen)
    }

    @Test
    fun `marked read and then unread offline, one change goes out`() = runTest {
        val uid = server.deliver("a")
        val phone = Phone()
        val repo = phone.signedIn()
        val validity = repo.loadPage("INBOX", null).uidValidity
        val changes = changesOf(repo)
        offline = true

        repo.setSeen(phone.account.signInNow, "INBOX", validity, listOf(uid), seen = true)
        repo.setSeen(phone.account.signInNow, "INBOX", validity, listOf(uid), seen = false)
        repo.lastMarkSent()
        offline = false
        repo.sendPendingSeen()
        runCurrent()

        assertEquals(listOf(FakeMailServer.SeenStore("B10000001", "INBOX", listOf(uid), false)), server.seenStores.toList())
        assertFalse(seenOnServer(uid))
        assertFalse(repo.cachedPage("INBOX")!!.messages.single().flags.seen)
        val signIn = phone.account.signInNow
        assertEquals(listOf(MailChange.Seen("INBOX", uid, true, signIn), MailChange.Seen("INBOX", uid, false, signIn)), changes.toList())
    }

    @Test
    fun `a change queued for a folder recreated since is dropped, and its list told to read it again`() = runTest {
        val uid = server.deliver("舊信")
        val phone = Phone()
        val repo = phone.signedIn()
        val validity = repo.loadPage("INBOX", null).uidValidity
        offline = true
        repo.setSeen(phone.account.signInNow, "INBOX", validity, listOf(uid), seen = true)
        repo.lastMarkSent()
        // Recreated meanwhile: the same UID names another mail now.
        server.folders.getValue("INBOX").clear()
        server.uidValidity = validity + 1
        server.nextUid = uid
        server.deliver("新信")
        val changes = changesOf(repo)
        offline = false

        assertFalse(repo.sendPendingSeen())
        runCurrent()

        assertTrue(server.seenStores.isEmpty())
        assertFalse(seenOnServer(uid))
        assertTrue(queued().isEmpty())
        assertEquals(MailChange.Changed("INBOX", phone.account.signInNow), changes.last())
    }

    /**
     * A mail opened from outside the cached page, its body not kept: the version comes from what
     * the phone knows of the folder now, its cached page's, its downloaded mail's or the inbox's last
     * STATUS, so the mark still needs no server.
     */
    @Test
    fun `a mark with no version of its own takes the one the phone knows the folder by`() = runTest {
        val uids = (1..60).map { server.deliver("m$it") }
        val sent = server.deliver("sent", folder = "寄件備份匣")
        val phone = Phone()
        val repo = phone.signedIn()
        val validity = repo.loadPage("INBOX", null).uidValidity
        repo.updateSearchIndex()
        offline = true

        repo.setSeen("INBOX", uids.first(), true)
        repo.setSeen("寄件備份匣", sent, true)

        assertEquals(
            setOf(PendingSeen(me, "INBOX", validity, uids.first(), true), PendingSeen(me, "寄件備份匣", validity, sent, true)),
            queued().toSet(),
        )
        assertTrue(phone.indexed(sent, "寄件備份匣")!!.flags.seen)
    }

    @Test
    fun `an inbox mark with nothing on the phone but the inbox's last STATUS is queued under it`() = runTest {
        val uid = server.deliver("a")
        val phone = Phone()
        val repo = phone.signedIn()
        offline = true

        repo.setSeen("INBOX", uid, true)

        assertEquals(listOf(PendingSeen(me, "INBOX", server.uidValidity, uid, true)), queued())
    }

    @Test
    fun `a mark of a folder the phone knows nothing of goes to the server at once, and fails with no network`() = runTest {
        val uid = server.deliver("a", folder = "寄件備份匣")
        val phone = Phone()
        val repo = phone.signedIn()
        val changes = changesOf(repo)
        offline = true

        val thrown = runCatching { repo.setSeen("寄件備份匣", uid, true) }.exceptionOrNull()
        runCurrent()

        assertTrue(thrown is MailError.Network)
        assertTrue(queued().isEmpty())
        assertTrue(changes.isEmpty())

        offline = false
        repo.setSeen("寄件備份匣", uid, true)
        assertTrue(seenOnServer(uid, "寄件備份匣"))
        assertTrue(queued().isEmpty())
    }

    @Test
    fun `a mark under an older version than the folder's page is dropped, and its list told to read it again`() = runTest {
        val uid = server.deliver("a")
        val phone = Phone()
        val repo = phone.signedIn()
        // A row the list read before the folder was recreated, and the page read since.
        val readUnder = repo.loadPage("INBOX", null).uidValidity
        server.uidValidity = readUnder + 1
        repo.loadPage("INBOX", null)
        val changes = changesOf(repo)
        offline = true

        val thrown = runCatching { repo.setSeen(phone.account.signInNow, "INBOX", readUnder, listOf(uid), seen = true) }.exceptionOrNull()
        runCurrent()

        assertTrue(thrown is MailError.FolderChanged)
        assertTrue(queued().isEmpty())
        assertFalse(repo.cachedPage("INBOX")!!.messages.single().flags.seen)
        assertEquals(listOf(MailChange.Changed("INBOX", phone.account.signInNow)), changes.toList())
    }

    @Test
    fun `a sign-out drops the queue, and the same student signing in again sends none of it`() = runTest {
        val uid = server.deliver("a")
        val phone = Phone()
        val repo = phone.signedIn()
        repo.loadPage("INBOX", null)
        offline = true
        repo.setSeen("INBOX", uid, true)
        repo.lastMarkSent()

        phone.account.signOut(SignOutReason.MAIL)
        assertTrue(queued().isEmpty())
        // And the run that would have sent it once the network was back.
        assertEquals(1, seenScheduler.cancels)
        offline = false
        phone.signedIn()
        repo.sendPendingSeen()
        repo.loadPage("INBOX", null)

        assertTrue(server.seenStores.isEmpty())
        assertFalse(seenOnServer(uid))
    }

    @Test
    fun `another student signing in over this one drops the queue, and nothing goes out as them`() = runTest {
        val uid = server.deliver("a")
        val phone = Phone()
        val repo = phone.signedIn()
        repo.loadPage("INBOX", null)
        offline = true
        repo.setSeen("INBOX", uid, true)
        repo.lastMarkSent()
        offline = false

        phone.signedIn("b10000002")
        assertTrue(queued().isEmpty())
        repo.sendPendingSeen()
        repo.loadPage("INBOX", null)

        assertTrue(server.seenStores.isEmpty())
        assertFalse(seenOnServer(uid))
    }

    @Test
    fun `the same student typing the password again keeps the queue, which goes out as them`() = runTest {
        val uid = server.deliver("a")
        val phone = Phone()
        val repo = phone.signedIn()
        repo.loadPage("INBOX", null)
        offline = true
        repo.setSeen("INBOX", uid, true)
        repo.lastMarkSent()
        offline = false

        phone.signedIn()
        assertEquals(1, queued().size)
        repo.sendPendingSeen()

        assertEquals(listOf(FakeMailServer.SeenStore("B10000001", "INBOX", listOf(uid), true)), server.seenStores.toList())
    }

    @Test
    fun `a rejected password keeps the queue, sends nothing and asks for no retry until the student signs in again`() = runTest {
        val uid = server.deliver("a")
        val phone = Phone()
        val repo = phone.signedIn()
        repo.loadPage("INBOX", null)
        offline = true
        repo.setSeen("INBOX", uid, true)
        repo.lastMarkSent()
        offline = false
        phone.account.onAuthFailure()

        assertFalse(repo.sendPendingSeen())
        assertTrue(server.seenStores.isEmpty())
        assertEquals(1, queued().size)

        phone.signedIn()
        repo.sendPendingSeen()
        assertTrue(seenOnServer(uid))
    }

    @Test
    fun `the queue outlives the app, and the next run shows it and sends it`() = runTest {
        val uid = server.deliver("a")
        val first = Phone()
        val validity = first.signedIn().loadPage("INBOX", null).uidValidity
        offline = true
        first.repo.setSeen(first.account.signInNow, "INBOX", validity, listOf(uid), seen = true)
        first.repo.lastMarkSent()

        // The app is gone, and opens again with the network back.
        val next = Phone()
        assertTrue(next.repo.cachedPage("INBOX")!!.messages.single().flags.seen)
        offline = false
        next.repo.sendPendingSeen()

        assertTrue(seenOnServer(uid))
        assertTrue(queued().isEmpty())
    }

    @Test
    fun `the message screen's own mark-read needs no server, and names the version the mail was read under`() = runTest {
        val listed = server.deliver("listed")
        val phone = Phone()
        val repo = phone.signedIn()
        val validity = repo.loadPage("INBOX", null).uidValidity
        // A mail opened from a notification: its body on the phone, its row not.
        val notified = server.deliver("notified")
        repo.body("INBOX", notified)
        offline = true

        repo.setSeen("INBOX", listed, true)
        repo.setSeen("INBOX", notified, true)

        assertTrue(repo.cachedPage("INBOX")!!.messages.single { it.uid == listed }.flags.seen)
        assertEquals(
            setOf(PendingSeen(me, "INBOX", validity, listed, true), PendingSeen(me, "INBOX", validity, notified, true)),
            queued().toSet(),
        )
    }

    /** The background check, on a connection of its own, which is online whatever [offline] says; [beforeFetch] runs as it reads the inbox. */
    private fun Phone.checker(notifier: RecordingNotifier, afterFetch: () -> Unit = {}, beforeFetch: () -> Unit = {}) = MailChecker(
        account, state,
        MailSessionFactory { creds ->
            val session = server.factory().open(creds)
            object : MailSession by session {
                override fun fetchSince(folder: String, fromUid: Long): List<MailSummary> {
                    beforeFetch()
                    return session.fetchSince(folder, fromUid).also { afterFetch() }
                }
            }
        },
        notifier, cache, { repo },
    ) { 1_000_000L }

    @Test
    fun `the background check sends what is queued first, and does not notify a mail read offline`() = runTest {
        val phone = Phone()
        val repo = phone.signedIn()
        val notifier = RecordingNotifier()
        // The sign-in set what the check has seen: the inbox as it was then.
        val checker = phone.checker(notifier)
        // New mail, on the list's page but past what the check last saw; read on the phone offline.
        val uid = server.deliver("new")
        val validity = repo.loadPage("INBOX", null).uidValidity
        offline = true
        repo.setSeen(phone.account.signInNow, "INBOX", validity, listOf(uid), seen = true)
        repo.lastMarkSent()

        val outcome = checker.check(CheckSource.WORKER)

        assertEquals(CheckOutcome.NewMail(0), outcome)
        assertTrue(notifier.posted.isEmpty())
        assertTrue(seenOnServer(uid))
        assertTrue(queued().isEmpty())
    }

    @Test
    fun `a mail read on the phone while the check reads the inbox is not notified`() = runTest {
        val phone = Phone()
        val repo = phone.signedIn()
        val notifier = RecordingNotifier()
        val uid = server.deliver("new")
        val validity = repo.loadPage("INBOX", null).uidValidity
        val checker = phone.checker(notifier) {
            // Read with the phone offline, after the check sent the queue: the server still has it unread.
            runBlocking { repo.setSeen(phone.account.signInNow, "INBOX", validity, listOf(uid), seen = true) }
        }
        state.inboxUidValidity = validity
        state.inboxSeenUidNext = uid
        offline = true

        val outcome = checker.check(CheckSource.WORKER)

        assertEquals(CheckOutcome.NewMail(0), outcome)
        assertTrue(notifier.posted.isEmpty())
        assertFalse(seenOnServer(uid))
        assertEquals(1, queued().size)
    }

    /** The check sends on a connection of its own; what the server refuses there is read back as the mail screens' is. */
    @Test
    fun `a change the server refuses during the mail check is read back into the phone and the lists`() = runTest {
        val uid = server.deliver("a")
        val phone = Phone()
        val repo = phone.signedIn()
        val validity = repo.loadPage("INBOX", null).uidValidity
        offline = true
        repo.setSeen(phone.account.signInNow, "INBOX", validity, listOf(uid), seen = true)
        repo.lastMarkSent()
        offline = false
        val changes = changesOf(repo)
        server.refuseSeenAfter = 0

        phone.checker(RecordingNotifier()).check(CheckSource.WORKER)
        runCurrent()

        assertTrue(queued().isEmpty())
        assertFalse(seenOnServer(uid))
        assertFalse(repo.cachedPage("INBOX")!!.messages.single().flags.seen)
        assertEquals(
            listOf(MailChange.Seen("INBOX", uid, false, phone.account.signInNow), MailChange.Refused("INBOX", setOf(uid), phone.account.signInNow)),
            changes.toList(),
        )
    }

    /** As the mail screens' sends do, the check reads back what was refused before a later part failed. */
    @Test
    fun `a check whose later part is cut off still reads back the part the server refused before it`() = runTest {
        val uids = (1..MailRepository.SEEN_STORE_UIDS + 1).map { server.deliver("m$it") }
        val phone = Phone()
        val repo = phone.signedIn()
        val validity = repo.loadPage("INBOX", null).uidValidity
        offline = true
        repo.setSeen(phone.account.signInNow, "INBOX", validity, uids, seen = true)
        repo.lastMarkSent()
        offline = false
        val changes = changesOf(repo)
        // The check's first STORE is refused, on a connection that still answers, and drops on the second.
        server.queueCallErrors(MailError.Protocol("NO STORE refused"), null, MailError.Network())

        val outcome = phone.checker(RecordingNotifier()).check(CheckSource.WORKER)
        runCurrent()

        assertTrue("on a fresh connection, the marks cut off", outcome is CheckOutcome.NoChange || outcome is CheckOutcome.NewMail)
        val firstPart = uids.take(MailRepository.SEEN_STORE_UIDS)
        val page = repo.cachedPage("INBOX")!!.messages.associateBy { it.uid }
        assertFalse("read back as the server has it", page.getValue(firstPart.last()).flags.seen)
        assertTrue(MailChange.Seen("INBOX", firstPart.last(), false, phone.account.signInNow) in changes)
        // The part the dropped connection kept went with the read-back's own hold.
        assertTrue(page.getValue(uids.last()).flags.seen)
        assertTrue(seenOnServer(uids.last()))
        assertTrue(queued().isEmpty())
    }


    /**
     * The state file refusing to store the queue loses nothing the process can still send: the
     * queue in memory is the one it sends (#840). Only a process gone before the send loses it.
     */
    @Test
    fun `a mark the state file cannot store still shows on the phone, and goes out from memory`() = runTest {
        val uid = server.deliver("a")
        val phone = Phone()
        val repo = phone.signedIn()
        val validity = repo.loadPage("INBOX", null).uidValidity
        state.failPendingWrites = true
        offline = true

        repo.setSeen(phone.account.signInNow, "INBOX", validity, listOf(uid), seen = true)
        repo.lastMarkSent()

        assertTrue(repo.cachedPage("INBOX")!!.messages.single().flags.seen)
        assertEquals(listOf(PendingSeen(me, "INBOX", validity, uid, true)), queued())
        offline = false
        repo.sendPendingSeen()
        assertTrue(seenOnServer(uid))
        assertTrue(queued().isEmpty())
    }

    @Test
    fun `a mark kept in memory only is dropped like any other once its folder is recreated`() = runTest {
        val uid = server.deliver("舊信")
        val phone = Phone()
        val repo = phone.signedIn()
        repo.loadPage("INBOX", null)
        state.failPendingWrites = true
        offline = true
        repo.setSeen("INBOX", uid, true)
        repo.lastMarkSent()
        server.folders.getValue("INBOX").clear()
        server.uidValidity++
        server.nextUid = uid
        server.deliver("新信")
        offline = false

        repo.sendPendingSeen()

        assertTrue(server.seenStores.isEmpty())
        assertFalse(seenOnServer(uid))
        assertTrue(queued().isEmpty())
    }

    /**
     * Two marks of one mail, the first stopped between its writes to the phone while the second is
     * made: the phone ends as the second left it, and so does the server.
     */
    @Test
    fun `two marks of one mail end in the order they were made, on the phone and on the server`() = runTest {
        val uid = server.deliver("a")
        val phone = Phone()
        val repo = phone.signedIn()
        repo.updateSearchIndex()
        val validity = repo.loadPage("INBOX", null).uidValidity
        val signIn = phone.account.signInNow
        val changes = changesOf(repo)
        var second: Thread? = null
        onIndexFlags = {
            onIndexFlags = null
            // The first mark, "read", is on the phone's cache and on its way to the index.
            second = thread { runBlocking { repo.setSeen(signIn, "INBOX", validity, listOf(uid), seen = false) } }
            second.join(500)
        }

        repo.setSeen(signIn, "INBOX", validity, listOf(uid), seen = true)
        second!!.join(10_000)
        repo.lastMarkSent()
        repo.sendPendingSeen()
        runCurrent()

        assertFalse(seenOnServer(uid))
        assertFalse(repo.cachedPage("INBOX")!!.messages.single().flags.seen)
        assertFalse(phone.indexed(uid)!!.flags.seen)
        assertEquals(MailChange.Seen("INBOX", uid, false, signIn), changes.last { it is MailChange.Seen })
        assertTrue(queued().isEmpty())
    }

    /** A read-back of a refused STORE writes the server's flags over nothing marked since: the newer mark stands. */
    @Test
    fun `a read-back does not write over a mark made while it was being written`() = runTest {
        val uid = server.deliver("a")
        val phone = Phone()
        val repo = phone.signedIn()
        repo.updateSearchIndex()
        val validity = repo.loadPage("INBOX", null).uidValidity
        val signIn = phone.account.signInNow
        offline = true
        repo.setSeen(signIn, "INBOX", validity, listOf(uid), seen = true)
        repo.lastMarkSent()
        offline = false
        val changes = changesOf(repo)
        // The STORE is refused, and its read-back says unread; as that is written, read again.
        server.refuseSeenAfter = 0
        var newer: Thread? = null
        onIndexFlags = { flags ->
            if (flags[uid]?.seen == false) {
                onIndexFlags = null
                server.refuseSeenAfter = null
                newer = thread { runBlocking { repo.setSeen(signIn, "INBOX", validity, listOf(uid), seen = true) } }
                newer.join(500)
            }
        }

        repo.sendPendingSeen()
        newer!!.join(10_000)
        repo.lastMarkSent()
        repo.sendPendingSeen()
        runCurrent()

        assertTrue(seenOnServer(uid))
        assertTrue(repo.cachedPage("INBOX")!!.messages.single().flags.seen)
        assertTrue(phone.indexed(uid)!!.flags.seen)
        assertEquals(MailChange.Seen("INBOX", uid, true, signIn), changes.last { it is MailChange.Seen })
        assertTrue(queued().isEmpty())
    }

    /** One made after the server answered the read-back and before it is written: the read-back leaves that mail be. */
    @Test
    fun `a read-back leaves alone a mail marked after the server answered it`() = runTest {
        val uid = server.deliver("a")
        val phone = Phone()
        val repo = phone.signedIn()
        repo.updateSearchIndex()
        val validity = repo.loadPage("INBOX", null).uidValidity
        val signIn = phone.account.signInNow
        offline = true
        repo.setSeen(signIn, "INBOX", validity, listOf(uid), seen = true)
        repo.lastMarkSent()
        offline = false
        server.refuseSeenAfter = 0
        onRefreshFlags = {
            onRefreshFlags = null
            server.refuseSeenAfter = null
            thread { runBlocking { repo.setSeen(signIn, "INBOX", validity, listOf(uid), seen = true) } }.join(10_000)
        }

        repo.sendPendingSeen()
        repo.lastMarkSent()
        repo.sendPendingSeen()

        assertTrue(seenOnServer(uid))
        assertTrue(repo.cachedPage("INBOX")!!.messages.single().flags.seen)
        assertTrue(phone.indexed(uid)!!.flags.seen)
    }

    /**
     * A refused STORE's read-back runs after whatever request sent the queue, the Flag menu's
     * check among them, whose callers expect only a [MailError]. An index it cannot write, as on a
     * full disk, is only the index: the request still answers, and the rest of the read-back lands.
     */
    @Test
    fun `a read-back the index cannot take still lets the request it followed answer`() = runTest {
        val uid = server.deliver("a")
        val phone = Phone()
        val repo = phone.signedIn()
        repo.updateSearchIndex()
        val validity = repo.loadPage("INBOX", null).uidValidity
        val signIn = phone.account.signInNow
        offline = true
        repo.setSeen(signIn, "INBOX", validity, listOf(uid), seen = true)
        repo.lastMarkSent()
        offline = false
        val changes = changesOf(repo)
        // The STORE is refused, and the read-back's write of the server's flag to the index fails.
        server.refuseSeenAfter = 0
        onIndexFlags = { flags -> if (flags[uid]?.seen == false) throw IllegalStateException("disk full") }

        assertTrue(repo.storesFlagged("INBOX"))
        runCurrent()

        assertFalse(seenOnServer(uid))
        assertTrue(queued().isEmpty())
        assertFalse(repo.cachedPage("INBOX")!!.messages.single().flags.seen)
        assertEquals(MailChange.Seen("INBOX", uid, false, signIn), changes.last { it is MailChange.Seen })
    }

    /** As above, where the read-back itself fails and its mail cannot leave the index. */
    @Test
    fun `a failed read-back the index cannot take still lets the request it followed answer`() = runTest {
        val uid = server.deliver("a")
        val phone = Phone()
        val repo = phone.signedIn()
        repo.updateSearchIndex()
        val validity = repo.loadPage("INBOX", null).uidValidity
        val signIn = phone.account.signInNow
        offline = true
        repo.setSeen(signIn, "INBOX", validity, listOf(uid), seen = true)
        repo.lastMarkSent()
        offline = false
        val changes = changesOf(repo)
        // The STORE is refused, its read-back is refused too, and its mail cannot leave the index.
        server.refuseSeenAfter = 0
        onRefreshFlags = { throw MailError.Protocol("NO FETCH refused") }
        onIndexRemove = { uids -> if (uid in uids) throw IllegalStateException("disk full") }

        assertTrue(repo.storesFlagged("INBOX"))
        runCurrent()

        assertTrue(queued().isEmpty())
        assertEquals("the folder is read again", MailChange.Changed("INBOX", signIn), changes.last { it !is MailChange.Refused })
    }

    /**
     * Sends what is queued on a connection of the server's own, as the background check would on
     * its: the queue empties while a read of the repository's is still out.
     */
    private fun flushElsewhere() {
        PendingSeenQueue(state).sendOn(server.factory().open(MailCredentials("B10000001", "pw")), me, state.clears, PendingSeenDrops())
    }

    /** Marks [uid] read on the phone and has it flushed elsewhere, from inside a server read of the repository's. */
    private fun MailRepository.readAndFlushElsewhere(signIn: SignIn, validity: Long, uid: Long) {
        runBlocking { setSeen(signIn, "INBOX", validity, listOf(uid), seen = true) }
        flushElsewhere()
        assertTrue("flushed before the read writes", queued().isEmpty())
    }

    /** Read-your-writes, 1 of 4: the search index's flag refresh. */
    @Test
    fun `an index flag refresh read before a mark that has gone out since does not write over it`() = runTest {
        val uid = server.deliver("a")
        val phone = Phone()
        val repo = phone.signedIn()
        var now = 1_000_000L
        repo.clock = { now }
        repo.updateSearchIndex()
        val validity = repo.loadPage("INBOX", null).uidValidity
        val signIn = phone.account.signInNow
        now += MailRepository.INDEX_RESYNC_MS
        onRefreshFlags = {
            onRefreshFlags = null
            repo.readAndFlushElsewhere(signIn, validity, uid)
        }

        repo.updateSearchIndex()

        assertTrue(seenOnServer(uid))
        assertTrue(phone.indexed(uid)!!.flags.seen)
    }

    /** Read-your-writes, 2 of 4: a page, whose UID listing goes out after the page was read. */
    @Test
    fun `a page read before a mark that has gone out since does not write over it`() = runTest {
        val uid = server.deliver("a")
        val phone = Phone()
        val repo = phone.signedIn()
        val validity = repo.loadPage("INBOX", null).uidValidity
        val signIn = phone.account.signInNow
        onAllUids = {
            onAllUids = null
            repo.readAndFlushElsewhere(signIn, validity, uid)
        }

        val page = repo.loadPage("INBOX", null)

        assertTrue(seenOnServer(uid))
        assertTrue(page.messages.single().flags.seen)
        assertTrue(repo.cachedPage("INBOX")!!.messages.single().flags.seen)
    }

    /** Read-your-writes, 3 of 4: a refused STORE's read-back. */
    @Test
    fun `a read-back read before a mark that has gone out since does not write over it`() = runTest {
        val uid = server.deliver("a")
        val phone = Phone()
        val repo = phone.signedIn()
        repo.updateSearchIndex()
        val validity = repo.loadPage("INBOX", null).uidValidity
        val signIn = phone.account.signInNow
        offline = true
        repo.setSeen(signIn, "INBOX", validity, listOf(uid), seen = false)
        repo.lastMarkSent()
        offline = false
        server.refuseSeenAfter = 0
        val changes = changesOf(repo)
        onRefreshFlags = {
            onRefreshFlags = null
            server.refuseSeenAfter = null
            repo.readAndFlushElsewhere(signIn, validity, uid)
        }

        repo.sendPendingSeen()
        runCurrent()

        assertTrue(seenOnServer(uid))
        assertTrue(repo.cachedPage("INBOX")!!.messages.single().flags.seen)
        assertTrue(phone.indexed(uid)!!.flags.seen)
        assertEquals(MailChange.Seen("INBOX", uid, true, signIn), changes.last { it is MailChange.Seen })
    }

    /** Read-your-writes, 4 of 4: the background check, which would notify a mail read since it fetched it. */
    @Test
    fun `the background check does not notify a mail read and flushed after it fetched it`() = runTest {
        val phone = Phone()
        val repo = phone.signedIn()
        val notifier = RecordingNotifier()
        val uid = server.deliver("new")
        val validity = repo.loadPage("INBOX", null).uidValidity
        val signIn = phone.account.signInNow
        val checker = phone.checker(notifier, afterFetch = { repo.readAndFlushElsewhere(signIn, validity, uid) })

        val outcome = checker.check(CheckSource.WORKER)

        assertEquals(CheckOutcome.NewMail(0), outcome)
        assertTrue(notifier.posted.isEmpty())
    }

    /** The run that sends the queue once the network is back is asked for with the mark, before any send of it ends. */
    @Test
    fun `a mark asks for the run that sends it before its own send has ended`() = runTest {
        val uid = server.deliver("a")
        val phone = Phone()
        val repo = phone.signedIn()
        val validity = repo.loadPage("INBOX", null).uidValidity
        val holding = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.onFetchPage = {
            server.onFetchPage = null
            holding.countDown()
            release.await(10, TimeUnit.SECONDS)
        }
        val page = async(Dispatchers.IO) { repo.loadPage("INBOX", null) }
        assertTrue(holding.await(10, TimeUnit.SECONDS))

        repo.setSeen(phone.account.signInNow, "INBOX", validity, listOf(uid), seen = true)

        assertEquals("asked for while its send still waits for the connection", 1, seenScheduler.requests)
        release.countDown()
        page.await()
        repo.lastMarkSent()
    }

    @Test
    fun `an app that starts with a queue on the phone asks for the run that sends it`() = runTest {
        PendingSeenQueue(state).add(me, state.clears, "INBOX", 1, listOf(1L), on = true)

        Phone()

        val deadline = System.currentTimeMillis() + 10_000
        while (seenScheduler.requests == 0 && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertEquals(1, seenScheduler.requests)
    }

    /** Read-your-writes for what goes back to the screen that asked: a mail's summary, for the message screen. */
    @Test
    fun `a summary read before a mark that has gone out since shows the mark`() = runTest {
        val uid = server.deliver("a")
        val phone = Phone()
        val repo = phone.signedIn()
        val signIn = phone.account.signInNow
        onFetchByUids = {
            onFetchByUids = null
            repo.readAndFlushElsewhere(signIn, server.uidValidity, uid)
        }

        val summary = repo.summary("INBOX", uid)!!

        assertTrue(seenOnServer(uid))
        assertTrue(summary.flags.seen)
    }

    /** As the summary's, for a search's results; a page of them more ([MailRepository.searchPage]) shares the same step. */
    @Test
    fun `search results read before a mark that has gone out since show the mark`() = runTest {
        val uid = server.deliver("hello")
        val phone = Phone()
        val repo = phone.signedIn()
        repo.updateSearchIndex()
        val signIn = phone.account.signInNow
        onFetchByUids = {
            onFetchByUids = null
            repo.readAndFlushElsewhere(signIn, server.uidValidity, uid)
        }

        val found = repo.search("INBOX", "hello").messages.single()

        assertTrue(seenOnServer(uid))
        assertTrue(found.flags.seen)
    }

    /** And the repository's flag refresh, which files what it read into the cache too. */
    @Test
    fun `a flag refresh read before a mark that has gone out since does not write over it`() = runTest {
        val uid = server.deliver("a")
        val phone = Phone()
        val repo = phone.signedIn()
        val validity = repo.loadPage("INBOX", null).uidValidity
        val signIn = phone.account.signInNow
        onRefreshFlags = {
            onRefreshFlags = null
            repo.readAndFlushElsewhere(signIn, validity, uid)
        }

        val flags = repo.refreshFlags("INBOX", listOf(uid))

        assertTrue(seenOnServer(uid))
        assertTrue(flags.getValue(uid).seen)
        assertTrue(repo.cachedPage("INBOX")!!.messages.single().flags.seen)
    }

    /**
     * A mark of a folder the phone knows no version of goes to the server at once; one sent while a
     * page of the folder is on its way, after the page was read and before it is saved, stands over
     * it as a queued mark does.
     */
    @Test
    fun `a mark sent at once between a page's read and its save stands over the page`() = runTest {
        val uid = server.deliver("sent", folder = "寄件備份匣")
        val phone = Phone()
        val repo = phone.signedIn()
        repo.seenSync.onSettling = {
            repo.seenSync.onSettling = null
            runBlocking { repo.setSeen("寄件備份匣", uid, true) }
        }

        val page = repo.loadPage("寄件備份匣", null)

        assertTrue(seenOnServer(uid, "寄件備份匣"))
        assertTrue(page.messages.single().flags.seen)
        assertTrue(repo.cachedPage("寄件備份匣")!!.messages.single().flags.seen)
    }

    /** Another student signing in over this one, with no sign-out, forgets the marks as a sign-out does. */
    @Test
    fun `another student signing in over this one forgets the marks kept for reads`() = runTest {
        val uid = server.deliver("a")
        val phone = Phone()
        val repo = phone.signedIn()
        val validity = repo.loadPage("INBOX", null).uidValidity
        MarkLedger.reading {
            repo.setSeen(phone.account.signInNow, "INBOX", validity, listOf(uid), seen = true)
            assertEquals(1, MarkLedger.size)

            phone.signedIn("b10000002")

            assertEquals(0, MarkLedger.size)
        }
    }

    /** The index's download of a mail it lacks, as its flag refresh: a mark made while the batch is out stands. */
    @Test
    fun `an index download read before a mark that has gone out since files the mark`() = runTest {
        val phone = Phone()
        val repo = phone.signedIn()
        val validity = repo.loadPage("INBOX", null).uidValidity
        val uid = server.deliver("a")
        val signIn = phone.account.signInNow
        onFetchByUids = {
            onFetchByUids = null
            repo.readAndFlushElsewhere(signIn, validity, uid)
        }

        repo.updateSearchIndex()

        assertTrue(seenOnServer(uid))
        assertTrue(phone.indexed(uid)!!.flags.seen)
    }

    /** A further page of a search's results, as its first: a mark made while it is out stands. */
    @Test
    fun `a page of search results read before a mark that has gone out since shows the mark`() = runTest {
        val uids = (1..MailRepository.PAGE_SIZE + 1).map { server.deliver("hello $it") }
        val phone = Phone()
        val repo = phone.signedIn()
        repo.updateSearchIndex()
        val signIn = phone.account.signInNow
        val first = repo.search("INBOX", "hello") as SearchOutcome.Server
        val rest = first.remaining
        assertEquals(listOf(uids.first()), rest)
        onFetchByUids = {
            onFetchByUids = null
            repo.readAndFlushElsewhere(signIn, server.uidValidity, uids.first())
        }

        val page = repo.searchPage("INBOX", rest)

        assertTrue(seenOnServer(uids.first()))
        assertTrue(page.messages.single().flags.seen)
    }

    /**
     * A page that began before a mark, saved after the mark was refused and read back, keeps the
     * server's flag: the refused mark does not come back from the ledger over the read-back's.
     */
    @Test
    fun `a page saved after a refused mark was read back keeps the server's flag`() = runTest {
        val uid = server.deliver("a")
        val phone = Phone()
        val repo = phone.signedIn()
        val validity = repo.loadPage("INBOX", null).uidValidity
        val signIn = phone.account.signInNow
        val sendWaiting = CountDownLatch(1)
        val letSendGo = CountDownLatch(1)
        onAllUids = {
            onAllUids = null
            // The mark's own send waits for this page's hold; it is held back until the page is saved.
            repo.holder.onWait = {
                repo.holder.onWait = null
                sendWaiting.countDown()
                letSendGo.await(10, TimeUnit.SECONDS)
            }
            runBlocking { repo.setSeen(signIn, "INBOX", validity, listOf(uid), seen = true) }
        }
        repo.seenSync.onSettling = {
            repo.seenSync.onSettling = null
            assertTrue(sendWaiting.await(10, TimeUnit.SECONDS))
            // Refused, and read back, after the page was read and before it is saved.
            server.refuseSeenAfter = 0
            runBlocking { repo.sendPendingSeen() }
        }

        val page = repo.loadPage("INBOX", null)
        letSendGo.countDown()
        repo.lastMarkSent()

        assertFalse(seenOnServer(uid))
        assertTrue(queued().isEmpty())
        assertFalse(page.messages.single().flags.seen)
        assertFalse(repo.cachedPage("INBOX")!!.messages.single().flags.seen)
    }
}
