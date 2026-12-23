package org.ntust.app.tigerduck.ui.screen.mail

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.ntust.app.tigerduck.auth.session.Account
import org.ntust.app.tigerduck.auth.session.AccountSession
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.mail.DEMO_FOLDERS
import org.ntust.app.tigerduck.mail.FakeDemoGate
import org.ntust.app.tigerduck.mail.FakeMailServer
import org.ntust.app.tigerduck.mail.InMemoryCredentialStore
import org.ntust.app.tigerduck.mail.InMemoryMailStateStore
import org.ntust.app.tigerduck.mail.MailAccount
import org.ntust.app.tigerduck.mail.MailBodyImages
import org.ntust.app.tigerduck.mail.MailRepository
import org.ntust.app.tigerduck.mail.MainDispatcherRule
import org.ntust.app.tigerduck.mail.RecordingNotifier
import org.ntust.app.tigerduck.mail.RecordingScheduler
import org.ntust.app.tigerduck.mail.SchoolMailRepository
import org.ntust.app.tigerduck.mail.SentCopyNotices
import org.ntust.app.tigerduck.mail.cancelAndJoinAllBlocking
import org.ntust.app.tigerduck.mail.compose.MessageBuilder
import org.ntust.app.tigerduck.mail.imap.ResolvedFolders
import org.ntust.app.tigerduck.mail.index.InMemoryMailSearchIndex
import org.ntust.app.tigerduck.mail.index.RecordingIndexScheduler
import org.ntust.app.tigerduck.mail.schoolMailSite
import org.ntust.app.tigerduck.mail.smtp.MailSender
import org.ntust.app.tigerduck.mail.smtp.MailTransport
import org.ntust.app.tigerduck.mail.store.MailCache
import org.ntust.app.tigerduck.mail.sync.MailChecker
import org.ntust.app.tigerduck.mail.testApplicationScope
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.ui.screen.mail.SchoolMailListViewModel.LoadState
import org.ntust.app.tigerduck.util.JvmContext
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext

/**
 * The app-wide demo begins over a real School Mail account: what the mail list shows of the real
 * account goes, and nothing of it still on its way lands in the demo's list.
 */
@OptIn(StartsAccountWork::class)
class SchoolMailAppDemoTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val tmp = TemporaryFolder()

    private val appScope = testApplicationScope()

    /** Every scope this test starts work on: the app's, each page's, and those it hands the pages and the reader. */
    private val scopes = mutableListOf(appScope)

    /**
     * Leaves every page as its screen would and stops the rest, then waits for all of it to end,
     * before the rule resets Main. A load the demo stopped still waits for the server's answer on
     * Dispatchers.IO, then comes back to the page's Main: after the rule reset it, that failed a
     * later runTest in the same JVM (#954). The scheduler runs what the cancellations queued on a
     * StandardTestDispatcher, such as the reader's that never ran.
     */
    @After
    fun stopEverything() = cancelAndJoinAllBlocking(scopes) { main.dispatcher.scheduler.advanceUntilIdle() }

    /** A scope of this test's own on [context], stopped in [stopEverything]. */
    private fun scope(context: CoroutineContext) = CoroutineScope(context).also { scopes += it }

    /** [page], left in [stopEverything]. */
    private fun <T : ViewModel> opened(page: T): T = page.also { scopes += it.viewModelScope }

    private val server = FakeMailServer().apply { folders["私人資料夾"] = mutableListOf() }
    private val state = InMemoryMailStateStore()

    /** The school's session, which mail counts as the demo with. */
    private val school = AccountSession(SignInSeries(), appScope)
    private val searchIndex = InMemoryMailSearchIndex()
    private lateinit var cache: MailCache
    private lateinit var account: MailAccount
    private lateinit var repo: MailRepository
    private lateinit var vm: SchoolMailListViewModel

    @Before
    fun setUp() {
        cache = MailCache(tmp.root)
        account = MailAccount(
            InMemoryCredentialStore(), state, server.factory(), cache, FakeDemoGate(), schoolMailSite(), RecordingScheduler(), RecordingNotifier(),
            appScope, session = AccountSession(SignInSeries(), appScope, alsoDemoWhile = school, account = Account.MAIL),
        )
        repo = MailRepository(
            account, server.factory(), cache, state, MailSender(MessageBuilder(), MailTransport { _, _ -> }, pause = {}),
            MessageBuilder(), FakeDemoGate(), searchIndex, RecordingIndexScheduler(), appScope,
        )
        runBlocking { account.signIn("b10000001", "pw") }
        server.deliver("the student's own mail")
        val checker = MailChecker(account, state, server.factory(), RecordingNotifier(), cache) { 0L }
        vm = opened(
            SchoolMailListViewModel(repo, account, checker, schoolMailSite(), { 0L }, SentCopyNotices(account, scope(main.dispatcher))),
        )
    }

    /** Runs the main dispatcher until [done], which the repository's own threads bring about; fails after ten seconds. */
    private fun waitFor(done: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!done()) {
            check(System.currentTimeMillis() < deadline) { "never happened" }
            main.dispatcher.scheduler.advanceUntilIdle()
            Thread.sleep(10)
        }
    }

    private fun enterTheDemo() {
        school.startDemo(school.current) {}
        main.dispatcher.scheduler.advanceUntilIdle()
    }

    @Test
    fun `the real account's mail on the list goes as the demo begins`() {
        vm.load()
        waitFor { vm.state.value.loadState is LoadState.Loaded }
        assertTrue(vm.state.value.displayed.isNotEmpty())

        enterTheDemo()

        assertEquals(SchoolMailListViewModel.UiState(), vm.state.value)
    }

    @Test
    fun `a folder list of the real account still out as the demo begins lands nowhere`() {
        val out = CountDownLatch(1)
        val answer = CountDownLatch(1)
        server.onListFolders = {
            server.onListFolders = null
            out.countDown()
            // No limit: an answer sent before the demo began would be the real account's to keep.
            answer.await()
        }
        val before = vm.viewModelScope.coroutineContext.job.children.toSet()
        vm.load()
        // The load: what the page started for the real account, its LIST included.
        val loading = vm.viewModelScope.coroutineContext.job.children.toSet() - before
        try {
            assertTrue(out.await(5, TimeUnit.SECONDS))
            enterTheDemo()
        } finally {
            answer.countDown()
        }
        // Not a wait for the page to stop loading: the demo set it idle before the answer came.
        runBlocking { withTimeout(10_000) { loading.forEach { it.join() } } }

        assertFalse("私人資料夾" in vm.state.value.others)
        assertEquals(emptyList<SchoolMailListViewModel.FolderChip>(), vm.state.value.chips)
        // The real account's own folder list, read where it is kept: the stored folders the
        // repository serves in the demo are the demo's, whatever the real account's say.
        assertNull(cache.loadFolderList("b10000001@mail.ntust.edu.tw"))
        assertEquals(DEMO_FOLDERS, runBlocking { repo.storedFolders() })
    }

    @Test
    fun `the demo's mail on the list goes as the demo ends, and no later answer of the demo lands`() {
        enterTheDemo()
        vm.load()
        waitFor { vm.state.value.loadState is LoadState.Loaded }
        assertTrue(vm.state.value.displayed.isNotEmpty())

        school.leaveDemo()
        main.dispatcher.scheduler.advanceUntilIdle()

        assertEquals(SchoolMailListViewModel.UiState(), vm.state.value)
    }

    @Test
    fun `the list left blank as the demo begins fills with the demo's mail at the minute's look`() {
        vm.load()
        waitFor { vm.state.value.loadState is LoadState.Loaded }
        vm.startPolling()
        // Not to the end of the queue, which the minute's poll keeps going for good.
        school.startDemo(school.current) {}
        main.dispatcher.scheduler.runCurrent()
        assertTrue(vm.state.value.displayed.isEmpty())

        main.dispatcher.scheduler.advanceTimeBy(SchoolMailListViewModel.POLL_MS + 1)
        val deadline = System.currentTimeMillis() + 10_000
        while (vm.state.value.loadState !is LoadState.Loaded) {
            check(System.currentTimeMillis() < deadline) { "the demo's list never loaded" }
            main.dispatcher.scheduler.runCurrent()
            Thread.sleep(10)
        }

        assertTrue(vm.state.value.displayed.isNotEmpty())
        assertTrue(vm.state.value.displayed.all { it.uid >= 1_000 })
        vm.stopPolling()
    }

    @Test
    fun `opening a demo inbox mail leaves the real account's notifications alone`() {
        enterTheDemo()
        val notifier = RecordingNotifier()
        // The server's folder list, told apart from the one the phone kept: what only the reader's LIST puts on screen.
        var served: ResolvedFolders? = null
        val watched = object : SchoolMailRepository by repo {
            override suspend fun folders(stillWanted: () -> Boolean) =
                repo.folders(stillWanted).let { it.copy(others = it.others + "伺服器") }.also { served = it }
        }
        val reader = opened(
            SchoolMailMessageViewModel(
                SavedStateHandle(mapOf("folder" to "INBOX", "uid" to 1001L)), watched, account, notifier, cache, schoolMailSite(),
                SentCopyNotices(account, appScope), main.dispatcher, MailBodyImages({ error("no fetch here") }, cache, main.dispatcher),
                AppPreferences(JvmContext()).mailTextSize,
            ),
        )

        reader.load()
        // Read, the mail having been unread: past the reader's own path to its notification.
        waitFor { (reader.state.value.content as? SchoolMailMessageViewModel.Content.Ready)?.summary?.flags?.seen == true }
        // And the server's folders on screen: past the other path.
        waitFor { served != null && reader.state.value.folders == served }
        main.dispatcher.scheduler.advanceUntilIdle()

        assertEquals(emptyList<Long>(), notifier.cancelledUids)
    }

    @Test
    fun `the search download's progress is not shown in the demo, and the real index stays`() {
        repeat(MailRepository.SEARCH_CATCH_UP + 2) { server.deliver("信 $it") }
        runBlocking { repo.search("INBOX", "信") }
        assertTrue("the catch-up left mail out", repo.searchIndexProgress.value != null)

        enterTheDemo()

        // The repository hears of the move on its own scope.
        val deadline = System.currentTimeMillis() + 10_000
        while (repo.searchIndexProgress.value != null) {
            check(System.currentTimeMillis() < deadline) { "the progress stayed on screen in the demo" }
            Thread.sleep(10)
        }
        assertTrue("the real index stays", searchIndex.allMail("b10000001@mail.ntust.edu.tw").isNotEmpty())
    }

    @Test
    fun `the reader does not follow mail into the demo before it hears the demo began`() {
        // A scope that never runs: the reader has not heard of the move yet.
        val reader = OpenMailReader(scope(StandardTestDispatcher(main.dispatcher.scheduler)), account) {}
        val opened = reader.signIn()

        school.startDemo(school.current) {}

        assertSame("not the demo's sign-in", opened, reader.signIn())
    }

    private fun reader(uid: Long) = opened(
        SchoolMailMessageViewModel(
            SavedStateHandle(mapOf("folder" to "INBOX", "uid" to uid)), repo, account, RecordingNotifier(), cache, schoolMailSite(),
            SentCopyNotices(account, appScope), main.dispatcher, MailBodyImages({ error("no fetch here") }, cache, main.dispatcher),
            AppPreferences(JvmContext()).mailTextSize,
        ),
    )

    @Test
    fun `a demo start whose preparing throws leaves an open mail readable, its source and a retry included`() {
        val open = reader(1)
        open.load()
        waitFor { open.state.value.content is SchoolMailMessageViewModel.Content.Ready }
        val second = server.deliver("another of the student's own")
        server.failBodyFetch = true
        val failed = reader(second)
        failed.load()
        waitFor { failed.state.value.content is SchoolMailMessageViewModel.Content.Failed }
        server.failBodyFetch = false

        assertTrue(runCatching { school.startDemo(school.current) { throw IllegalStateException("could not prepare") } }.isFailure)

        open.selectMode(SchoolMailMessageViewModel.ViewMode.SOURCE)
        waitFor { open.state.value.source != null || open.state.value.mode != SchoolMailMessageViewModel.ViewMode.SOURCE }
        assertTrue("the source read", open.state.value.source != null)
        failed.load()
        waitFor { failed.state.value.content !is SchoolMailMessageViewModel.Content.Loading && failed.state.value.content !is SchoolMailMessageViewModel.Content.LoadingBody }
        assertTrue("Retry read the mail", failed.state.value.content is SchoolMailMessageViewModel.Content.Ready)
    }
}
