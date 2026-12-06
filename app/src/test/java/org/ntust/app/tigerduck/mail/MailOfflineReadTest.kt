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
import org.ntust.app.tigerduck.mail.index.RecordingIndexScheduler
import org.ntust.app.tigerduck.mail.model.MailFlags
import org.ntust.app.tigerduck.mail.model.MailSummary
import org.ntust.app.tigerduck.mail.smtp.MailSender
import org.ntust.app.tigerduck.mail.smtp.MailTransport
import org.ntust.app.tigerduck.mail.store.MailCache
import org.ntust.app.tigerduck.mail.sync.CheckOutcome
import org.ntust.app.tigerduck.mail.sync.CheckSource
import org.ntust.app.tigerduck.mail.sync.MailChecker
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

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

    private val sessions = MailSessionFactory { creds ->
        if (offline) throw MailError.Network()
        val session = server.factory().open(creds)
        object : MailSession by session {
            override fun noop() {
                if (offline) throw MailError.Network()
                session.noop()
            }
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
            MessageBuilder(), FakeDemoGate(), searchIndex, RecordingIndexScheduler(), appScope, seenScheduler,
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
        // Its send tried at once, and asked to go again once the network is back.
        repo.lastMarkSent()
        assertEquals(1, seenScheduler.requests)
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
    fun `a mark the phone cannot store goes to the server at once, and changes the phone only once it is there`() = runTest {
        val uid = server.deliver("a")
        val phone = Phone()
        val repo = phone.signedIn()
        val validity = repo.loadPage("INBOX", null).uidValidity
        val changes = changesOf(repo)
        state.failPendingWrites = true

        repo.setSeen(phone.account.signInNow, "INBOX", validity, listOf(uid), seen = true)
        runCurrent()

        assertTrue(seenOnServer(uid))
        assertTrue(queued().isEmpty())
        assertTrue(repo.cachedPage("INBOX")!!.messages.single().flags.seen)
        assertEquals(listOf(MailChange.Seen("INBOX", uid, true, phone.account.signInNow)), changes.toList())
    }

    @Test
    fun `a mark the phone cannot store and the server cannot take fails, and changes nothing`() = runTest {
        val uid = server.deliver("a")
        val phone = Phone()
        val repo = phone.signedIn()
        val validity = repo.loadPage("INBOX", null).uidValidity
        val changes = changesOf(repo)
        state.failPendingWrites = true
        offline = true

        val thrown = runCatching { repo.setSeen(phone.account.signInNow, "INBOX", validity, listOf(uid), seen = true) }.exceptionOrNull()
        runCurrent()

        assertTrue(thrown is MailError.Network)
        assertTrue(queued().isEmpty())
        assertFalse(repo.cachedPage("INBOX")!!.messages.single().flags.seen)
        assertTrue(changes.isEmpty())
        assertFalse(seenOnServer(uid))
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
    private fun Phone.checker(notifier: RecordingNotifier, beforeFetch: () -> Unit = {}) = MailChecker(
        account, state,
        MailSessionFactory { creds ->
            val session = server.factory().open(creds)
            object : MailSession by session {
                override fun fetchSince(folder: String, fromUid: Long): List<MailSummary> {
                    beforeFetch()
                    return session.fetchSince(folder, fromUid)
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
        assertEquals(MailChange.Seen("INBOX", uid, false, phone.account.signInNow), changes.last())
    }

    /** Resolved once, the version goes with the mark on every path: the server at once included. */
    @Test
    fun `a mark sent at once because the queue could not store it keeps the version it found`() = runTest {
        val uid = server.deliver("舊信")
        val phone = Phone()
        val repo = phone.signedIn()
        repo.loadPage("INBOX", null)
        state.failPendingWrites = true
        // Recreated on the server since the page was read: the same UID names another mail now.
        server.folders.getValue("INBOX").clear()
        server.uidValidity++
        server.nextUid = uid
        server.deliver("新信")

        val thrown = runCatching { repo.setSeen("INBOX", uid, true) }.exceptionOrNull()

        assertTrue(thrown is MailError.FolderChanged)
        assertTrue(server.seenStores.isEmpty())
        assertFalse(seenOnServer(uid))
    }

    /**
     * Read queued offline; then the queue stops storing, and unread goes to the server at once. The
     * older "read" goes out first, in the hold, and its removal is not stored either: it must not
     * stay to show over, or go out again after, the newer change that already went out.
     */
    @Test
    fun `a mark sent at once outranks the older one queued, whatever the queue could store`() = runTest {
        val uid = server.deliver("a")
        val phone = Phone()
        val repo = phone.signedIn()
        val validity = repo.loadPage("INBOX", null).uidValidity
        offline = true
        repo.setSeen(phone.account.signInNow, "INBOX", validity, listOf(uid), seen = true)
        repo.lastMarkSent()
        state.failPendingWrites = true
        offline = false

        repo.setSeen(phone.account.signInNow, "INBOX", validity, listOf(uid), seen = false)

        assertFalse(seenOnServer(uid))
        assertTrue(queued().isEmpty())
        assertFalse(repo.cachedPage("INBOX")!!.messages.single().flags.seen)
        repo.sendPendingSeen()
        assertFalse(seenOnServer(uid))
        assertEquals(listOf(true, false), server.seenStores.map { it.seen })

        // Once the state file takes a write again, it holds what the memory does: a restart finds
        // no older "read" to send over the "unread" that went out.
        state.failPendingWrites = false
        val other = server.deliver("b")
        offline = true
        repo.setSeen(phone.account.signInNow, "INBOX", validity, listOf(other), seen = true)
        repo.lastMarkSent()
        state.restart()
        assertEquals(listOf(PendingSeen(me, "INBOX", validity, other, true)), queued())
    }

    /** As the mail screens' sends do, the check reads back what was refused before a later part failed. */
    @Test
    fun `a check whose later part fails still reads back the part the server refused before it`() = runTest {
        val uids = (1..MailRepository.SEEN_STORE_UIDS + 1).map { server.deliver("m$it") }
        val phone = Phone()
        val repo = phone.signedIn()
        val validity = repo.loadPage("INBOX", null).uidValidity
        offline = true
        repo.setSeen(phone.account.signInNow, "INBOX", validity, uids, seen = true)
        repo.lastMarkSent()
        offline = false
        val changes = changesOf(repo)
        // The check's first STORE is refused, and its connection drops on the second.
        server.queueCallErrors(MailError.Protocol("NO STORE refused"), MailError.Network())

        val outcome = phone.checker(RecordingNotifier()).check(CheckSource.WORKER)
        runCurrent()

        assertTrue(outcome is CheckOutcome.Failed && outcome.error is MailError.Network)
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
     * Each mark takes its place the moment it is made, before any wait. A "read" the queue could not
     * store waits for the connection to go at once; meanwhile the queue works again and "unread" is
     * queued. When the older one gets the connection, the newer one goes out first, in its hold, and
     * the older one must then not go out over it.
     */
    @Test
    fun `a mark sent at once that waited for the connection does not go out over a newer one`() = runTest {
        val uid = server.deliver("a")
        val phone = Phone()
        val repo = phone.signedIn()
        val validity = repo.loadPage("INBOX", null).uidValidity
        val signIn = phone.account.signInNow
        // A page held on the connection.
        val holding = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.onFetchPage = {
            server.onFetchPage = null
            holding.countDown()
            release.await(10, TimeUnit.SECONDS)
        }
        val page = async(Dispatchers.IO) { repo.loadPage("INBOX", null) }
        assertTrue(holding.await(10, TimeUnit.SECONDS))
        // "Read", which the queue cannot store, waits for the connection to go at once.
        val waiting = CountDownLatch(1)
        repo.holder.onWait = { waiting.countDown() }
        state.failPendingWrites = true
        val read = async(Dispatchers.IO) { runCatching { repo.setSeen(signIn, "INBOX", validity, listOf(uid), seen = true) } }
        assertTrue(waiting.await(10, TimeUnit.SECONDS))
        repo.holder.onWait = null
        // The queue works again, and "unread" is made after it.
        state.failPendingWrites = false
        repo.setSeen(signIn, "INBOX", validity, listOf(uid), seen = false)

        release.countDown()
        page.await()
        assertTrue(read.await().isSuccess)
        repo.lastMarkSent()

        assertFalse(seenOnServer(uid))
        assertFalse(repo.cachedPage("INBOX")!!.messages.single().flags.seen)
        assertTrue(queued().isEmpty())
        assertEquals(listOf(false), server.seenStores.map { it.seen })
        // Both marks through and nothing queued: nothing of them is held.
        assertEquals(0, repo.seenSync.marksHeld)
    }
}
