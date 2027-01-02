package org.ntust.app.tigerduck.ui.screen.mail

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.mail.FakeDemoGate
import org.ntust.app.tigerduck.mail.FakeMailServer
import org.ntust.app.tigerduck.mail.InMemoryCredentialStore
import org.ntust.app.tigerduck.mail.InMemoryMailStateStore
import org.ntust.app.tigerduck.mail.MailAccount
import org.ntust.app.tigerduck.mail.MailBodyImages
import org.ntust.app.tigerduck.mail.MailError
import org.ntust.app.tigerduck.mail.MailRepository
import org.ntust.app.tigerduck.mail.MainDispatcherRule
import org.ntust.app.tigerduck.mail.MarkFlag
import org.ntust.app.tigerduck.mail.PendingSeen
import org.ntust.app.tigerduck.mail.PendingSeenQueue
import org.ntust.app.tigerduck.mail.RecordingNotifier
import org.ntust.app.tigerduck.mail.RecordingScheduler
import org.ntust.app.tigerduck.mail.SentCopyNotices
import org.ntust.app.tigerduck.mail.cancelAndJoinAllBlocking
import org.ntust.app.tigerduck.mail.compose.MessageBuilder
import org.ntust.app.tigerduck.mail.imap.MailSession
import org.ntust.app.tigerduck.mail.imap.MailSessionFactory
import org.ntust.app.tigerduck.mail.imap.SpecialFolder
import org.ntust.app.tigerduck.mail.index.InMemoryMailSearchIndex
import org.ntust.app.tigerduck.mail.index.RecordingIndexScheduler
import org.ntust.app.tigerduck.mail.schoolMailSite
import org.ntust.app.tigerduck.mail.smtp.MailSender
import org.ntust.app.tigerduck.mail.smtp.MailTransport
import org.ntust.app.tigerduck.mail.store.MailCache
import org.ntust.app.tigerduck.mail.testApplicationScope
import org.ntust.app.tigerduck.ui.screen.mail.SchoolMailMessageViewModel.Content
import org.ntust.app.tigerduck.util.JvmContext
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The message screen with the real repository (#840): opening an unread mail with no network reads
 * it at once, on screen and on the phone, and queues it for the server; a change the server refuses
 * later shows on the open mail as the server has it.
 */
class SchoolMailMessageOfflineReadTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val tmp = TemporaryFolder()

    private val appScope = testApplicationScope()

    /** The app's scope, and each opened page's. */
    private val scopes = mutableListOf(appScope)

    /**
     * Leaves each page as its screen would, then waits for all of it to end, before the rule
     * resets Main. The page asks the server for its folders once the mail is on screen, which is
     * where these tests stop waiting: that request, still out on Dispatchers.IO, came back to the
     * page's Main after the rule reset it, and failed a later runTest in the same JVM.
     */
    @After
    fun stopEverything() = cancelAndJoinAllBlocking(scopes) { main.dispatcher.scheduler.advanceUntilIdle() }

    private val server = FakeMailServer()
    private val state = InMemoryMailStateStore()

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

    /** The page of the mail [uid], left in [stopEverything]. */
    private fun opened(uid: Long, repo: MailRepository, account: MailAccount, notifier: RecordingNotifier, cache: MailCache) =
        SchoolMailMessageViewModel(
            SavedStateHandle(mapOf("folder" to "INBOX", "uid" to uid)), repo, account, notifier, cache, schoolMailSite(),
            SentCopyNotices(account, appScope), main.dispatcher, MailBodyImages({ error("no fetch here") }, cache, main.dispatcher),
            AppPreferences(JvmContext()).mailTextSize,
        ).also { scopes += it.viewModelScope }

    /** Runs the main dispatcher until [done], which the repository's own threads bring about; fails after ten seconds. */
    private fun waitFor(done: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!done()) {
            check(System.currentTimeMillis() < deadline) { "never happened" }
            main.dispatcher.scheduler.advanceUntilIdle()
            Thread.sleep(10)
        }
    }

    @Test
    fun `an unread mail opened with no network reads as read on screen and on the phone, and is queued`() {
        val cache = MailCache(tmp.newFolder("cache"))
        val notifier = RecordingNotifier()
        val account = MailAccount(InMemoryCredentialStore(), state, server.factory(), cache, FakeDemoGate(), schoolMailSite(),
            RecordingScheduler(), notifier, appScope)
        val repo = MailRepository(account, sessions, cache, state, MailSender(MessageBuilder(), MailTransport { _, _ -> }, pause = {}),
            MessageBuilder(), FakeDemoGate(), InMemoryMailSearchIndex(), RecordingIndexScheduler(), appScope)
        val uid = server.deliver("a")
        // The list was open with the network there: the folders, the page and the mail's body on the phone.
        val validity = runBlocking {
            account.signIn("b10000001", "pw")
            repo.folders()
            repo.body("INBOX", uid)
            repo.loadPage("INBOX", null).uidValidity
        }
        offline = true
        val vm = opened(uid, repo, account, notifier, cache)

        vm.load()
        waitFor { (vm.state.value.content as? Content.Ready)?.summary?.flags?.seen == true }

        assertNull(vm.state.value.actionError)
        assertTrue(runBlocking { repo.cachedPage("INBOX") }!!.messages.single().flags.seen)
        assertEquals(listOf(PendingSeen("b10000001@mail.ntust.edu.tw", "INBOX", validity, uid, true)), PendingSeenQueue(state).of("b10000001@mail.ntust.edu.tw"))
        assertFalse(server.folders.getValue("INBOX").single().summary.flags.seen)
        // Its notification goes as it did.
        assertEquals(listOf(uid), notifier.cancelledUids)
    }

    /**
     * A cold start offline: the process that read the mail is gone, and a new one opens it from the
     * phone with no folder list ahead of it, as Thunderbird opens a downloaded mail from its local
     * store before it asks the server for anything.
     */
    @Test
    fun `a mail on the phone opens with no network on the next run of the app`() {
        val cache = MailCache(tmp.newFolder("cache"))
        val credentials = InMemoryCredentialStore()
        val uid = server.deliver("a", seen = true)
        // The run before this one, with the network: the folders, the page and the mail's body on the phone.
        fun run(notifier: RecordingNotifier = RecordingNotifier()): Pair<MailAccount, MailRepository> {
            val account = MailAccount(credentials, state, server.factory(), cache, FakeDemoGate(), schoolMailSite(),
                RecordingScheduler(), notifier, appScope)
            return account to MailRepository(account, sessions, cache, state, MailSender(MessageBuilder(), MailTransport { _, _ -> }, pause = {}),
                MessageBuilder(), FakeDemoGate(), InMemoryMailSearchIndex(), RecordingIndexScheduler(), appScope)
        }
        runBlocking {
            val (account, repo) = run()
            account.signIn("b10000001", "pw")
            repo.folders()
            repo.loadPage("INBOX", null)
            repo.body("INBOX", uid)
        }
        offline = true
        val notifier = RecordingNotifier()
        // The mail shows and its notification goes in one turn of the app's main thread. Here that turn
        // runs on the repository's thread, so this one can look in between: always, held until it has.
        val seenOnScreen = CountDownLatch(1)
        notifier.onCancelMessage = { seenOnScreen.await(10, TimeUnit.SECONDS) }
        val (account, repo) = run(notifier)
        val vm = opened(uid, repo, account, notifier, cache)

        vm.load()
        waitFor { vm.state.value.content !is Content.Loading && vm.state.value.content !is Content.LoadingBody }
        seenOnScreen.countDown()
        waitFor { notifier.cancelledUids.isNotEmpty() }

        assertEquals("a", (vm.state.value.content as Content.Ready).summary.subject)
        // The folders the phone kept: the inbox is known as the inbox, and the menu can move the mail.
        assertEquals(SpecialFolder.INBOX, vm.state.value.folderKind)
        assertTrue("回收筒" in vm.moveTargets())
        assertEquals(listOf(uid), notifier.cancelledUids)
        assertNull("the folder list's failure is not the mail's", vm.state.value.actionError)
    }

    @Test
    fun `a mark the server refuses later shows on the open mail as the server has it, and the mail stays open`() {
        val cache = MailCache(tmp.newFolder("cache"))
        val notifier = RecordingNotifier()
        val account = MailAccount(InMemoryCredentialStore(), state, server.factory(), cache, FakeDemoGate(), schoolMailSite(),
            RecordingScheduler(), notifier, appScope)
        val repo = MailRepository(account, sessions, cache, state, MailSender(MessageBuilder(), MailTransport { _, _ -> }, pause = {}),
            MessageBuilder(), FakeDemoGate(), InMemoryMailSearchIndex(), RecordingIndexScheduler(), appScope)
        val uid = server.deliver("a", seen = true)
        runBlocking {
            account.signIn("b10000001", "pw")
            repo.folders()
            repo.loadPage("INBOX", null)
        }
        val vm = opened(uid, repo, account, notifier, cache)
        vm.load()
        waitFor { vm.state.value.content is Content.Ready }
        server.refuseSeenAfter = 0

        vm.toggle(MarkFlag.SEEN)
        // The error reaches the page after the send itself is done.
        waitFor { repo.seenSync.sending?.isCompleted == true && vm.state.value.actionError != null }
        main.dispatcher.scheduler.advanceUntilIdle()

        assertTrue("read, as the server still has it", (vm.state.value.content as Content.Ready).summary.flags.seen)
        assertTrue(server.folders.getValue("INBOX").single().summary.flags.seen)
        assertFalse(vm.state.value.closed)
        assertTrue("with the usual error", vm.state.value.actionError is MailError.Protocol)
    }

    /**
     * A mail no cached page holds, such as a search hit, whose body the network failed: its header
     * was read from the server, which said the folder's version with it.
     */
    @Test
    fun `a mail off the cached page whose body failed is still deleted, under the version its header was read in`() {
        val cache = MailCache(tmp.newFolder("cache"))
        val notifier = RecordingNotifier()
        val account = MailAccount(InMemoryCredentialStore(), state, server.factory(), cache, FakeDemoGate(), schoolMailSite(),
            RecordingScheduler(), notifier, appScope)
        val repo = MailRepository(account, sessions, cache, state, MailSender(MessageBuilder(), MailTransport { _, _ -> }, pause = {}),
            MessageBuilder(), FakeDemoGate(), InMemoryMailSearchIndex(), RecordingIndexScheduler(), appScope)
        val uid = server.deliver("a", seen = true)
        runBlocking {
            account.signIn("b10000001", "pw")
            repo.folders()
        }
        server.failBodyFetch = true
        val vm = opened(uid, repo, account, notifier, cache)
        vm.load()
        waitFor { vm.state.value.content is Content.Failed }

        // Made anew since: the UID could name another mail by now.
        server.uidValidity++
        vm.delete()
        waitFor { vm.state.value.actionError != null }
        assertTrue(vm.state.value.actionError is MailError.FolderChanged)
        assertEquals(listOf("a"), server.subjects("INBOX"))

        server.uidValidity--
        vm.dismissActionError()
        // A Retry with no network reads no header, and forgets none.
        offline = true
        vm.load()
        waitFor { vm.state.value.content is Content.Failed }
        offline = false
        vm.delete()
        waitFor { vm.state.value.closed || vm.state.value.actionError != null }
        assertNull(vm.state.value.actionError)
        assertEquals(emptyList<String>(), server.subjects("INBOX"))
        assertEquals(listOf("a"), server.subjects("回收筒"))
    }
}
