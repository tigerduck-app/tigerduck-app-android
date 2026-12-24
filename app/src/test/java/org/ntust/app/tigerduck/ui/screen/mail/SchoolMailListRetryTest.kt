@file:OptIn(ExperimentalCoroutinesApi::class)

package org.ntust.app.tigerduck.ui.screen.mail

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.ntust.app.tigerduck.auth.PasswordAttempt
import org.ntust.app.tigerduck.auth.session.SignOutReason
import org.ntust.app.tigerduck.mail.FakeDemoGate
import org.ntust.app.tigerduck.mail.FakeMailServer
import org.ntust.app.tigerduck.mail.FakeSchoolMailRepository
import org.ntust.app.tigerduck.mail.InMemoryCredentialStore
import org.ntust.app.tigerduck.mail.InMemoryMailStateStore
import org.ntust.app.tigerduck.mail.MailAccount
import org.ntust.app.tigerduck.mail.MailError
import org.ntust.app.tigerduck.mail.MainDispatcherRule
import org.ntust.app.tigerduck.mail.RecordingNotifier
import org.ntust.app.tigerduck.mail.RecordingScheduler
import org.ntust.app.tigerduck.mail.SchoolMailRepository
import org.ntust.app.tigerduck.mail.SentCopyNotices
import org.ntust.app.tigerduck.mail.WaitingMarks
import org.ntust.app.tigerduck.mail.cancelAndJoinBlocking
import org.ntust.app.tigerduck.mail.imap.FolderSelection
import org.ntust.app.tigerduck.mail.imap.ResolvedFolders
import org.ntust.app.tigerduck.mail.mailSummary
import org.ntust.app.tigerduck.mail.model.MailPage
import org.ntust.app.tigerduck.mail.schoolMailSite
import org.ntust.app.tigerduck.mail.signInNow
import org.ntust.app.tigerduck.mail.store.MailCache
import org.ntust.app.tigerduck.mail.sync.MailChecker
import org.ntust.app.tigerduck.mail.testApplicationScope
import org.ntust.app.tigerduck.ui.component.RetryWaits
import org.ntust.app.tigerduck.ui.screen.mail.SchoolMailListViewModel.LoadState

/**
 * A folder load that lost the mail server is asked again after 1 s, 3 s and 5 s before the dot
 * turns red (#883), and never once a try has sent the password.
 */
class SchoolMailListRetryTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val tmp = TemporaryFolder()

    /** The fake, telling the attempt a request runs in of the password as the real connection does. */
    private class Repository(val fake: FakeSchoolMailRepository) : SchoolMailRepository by fake {
        /** How many of the next requests log in first. */
        var logins = 0
        var passwordsSent = 0
        val marks = mutableListOf<WaitingMarks?>()

        private suspend fun connect() {
            marks += currentCoroutineContext()[WaitingMarks]
            if (logins == 0) return
            logins--
            passwordsSent++
            currentCoroutineContext()[PasswordAttempt]?.sentPassword = true
        }

        override suspend fun folders(stillWanted: () -> Boolean): ResolvedFolders {
            connect()
            return fake.folders(stillWanted)
        }

        override suspend fun loadPage(folder: String, beforeSeq: Int?, limit: Int, background: Boolean, stillWanted: () -> Boolean): MailPage {
            if (!background) connect()
            return fake.loadPage(folder, beforeSeq, limit, background, stillWanted)
        }
    }

    private val fake = FakeSchoolMailRepository()
    private val repo = Repository(fake)
    private val appScope = testApplicationScope()
    private var online = true
    private lateinit var account: MailAccount
    private lateinit var vm: SchoolMailListViewModel

    /** A retry still waiting would hear the next test's [RetryWaits.hurry], with Main gone. */
    @After
    fun tearDown() {
        vm.viewModelScope.cancel()
        appScope.cancelAndJoinBlocking()
    }

    @Before
    fun setUp() {
        val server = FakeMailServer()
        val state = InMemoryMailStateStore()
        account = MailAccount(InMemoryCredentialStore(), state, server.factory(), MailCache(tmp.root),
            FakeDemoGate(), schoolMailSite(), RecordingScheduler(), RecordingNotifier(), appScope)
        runBlocking { account.signIn("b10000001", "pw") }
        fake.currentSignIn = { account.signInNow }
        val checker = MailChecker(account, state, server.factory(), RecordingNotifier(), MailCache(tmp.root)) { 0L }
        vm = SchoolMailListViewModel(repo, account, checker, schoolMailSite(), { main.dispatcher.scheduler.currentTime },
            SentCopyNotices(account, CoroutineScope(main.dispatcher)), MailRetry { online })
        fake.add("INBOX", mailSummary(1), mailSummary(2))
        fake.add(SENT, mailSummary(3))
    }

    private fun passTime(ms: Long) = main.dispatcher.scheduler.run { advanceTimeBy(ms); runCurrent() }

    private val loadState get() = vm.state.value.loadState

    private fun failed() = loadState is LoadState.Failed

    /** The inbox alone on screen, loaded, with what was asked so far forgotten. */
    private fun openInbox() {
        vm.load()
        vm.selectFolder(FolderSelection.Real("INBOX"))
        assertTrue("$loadState", loadState is LoadState.Loaded)
        passTime(1_000) // the warm of the other folders
        fake.loadsSent.clear()
        repo.marks.clear()
    }

    @Test
    fun `a lost server is asked again, the dot spinning until the page lands`() {
        openInbox()
        fake.loadError = MailError.Network()
        vm.refresh()
        assertTrue("$loadState", loadState is LoadState.Loading)
        passTime(3_999)
        assertTrue("$loadState", loadState is LoadState.Loading)
        assertEquals(listOf("INBOX", "INBOX"), fake.loadsSent)

        fake.loadError = null
        passTime(1)

        assertTrue("$loadState", loadState is LoadState.Loaded)
        assertEquals(listOf("INBOX", "INBOX", "INBOX"), fake.loadsSent.take(3))
    }

    @Test
    fun `the dot turns red after the last try alone`() {
        openInbox()
        fake.loadError = MailError.Network()
        vm.refresh()
        passTime(8_999)
        assertEquals(3, fake.loadsSent.size)
        assertTrue("$loadState", loadState is LoadState.Loading)
        passTime(1)

        assertTrue((loadState as LoadState.Failed).error is MailError.Network)
        passTime(60_000)
        assertEquals(4, fake.loadsSent.size)
    }

    @Test
    fun `the folder list of a cold start is asked again too`() {
        fake.foldersError = MailError.Network()
        vm.load()
        assertTrue("$loadState", loadState is LoadState.Loading)
        fake.foldersError = null
        passTime(1_000)

        assertEquals(2, fake.foldersSent)
        assertTrue("$loadState", loadState is LoadState.Loaded)
    }

    /** The school may count a login whose answer was lost, so one is never sent after another. */
    @Test
    fun `a try that sent the password is the last`() {
        openInbox()
        fake.loadError = MailError.Network()
        repo.logins = 1
        vm.refresh()

        assertTrue("red at once, with what failed", (loadState as LoadState.Failed).error is MailError.Network)
        passTime(60_000)
        assertEquals(1, repo.passwordsSent)
        assertEquals(1, fake.loadsSent.size)
    }

    @Test
    fun `a held connection lost is opened again once, and never twice`() {
        openInbox()
        fake.loadError = MailError.Network()
        vm.refresh()
        repo.logins = Int.MAX_VALUE // from the retry on, each request logs in

        passTime(1_000)

        assertTrue(failed())
        passTime(60_000)
        assertEquals(1, repo.passwordsSent)
    }

    /** One load is one budget: the login its folder list made is the only one. */
    @Test
    fun `a page lost after the folder list logged in is not asked for again`() {
        repo.logins = 1
        fake.loadError = MailError.Network()
        vm.load()

        assertTrue("$loadState", failed())
        passTime(20_000)
        assertEquals(1, repo.passwordsSent)
        assertEquals(1, fake.loadsSent.size)
    }

    @Test
    fun `a refused password, a busy server and an untrusted one are reported at once`() {
        openInbox()
        for (error in listOf(MailError.ServerBusy(), MailError.Certificate(), MailError.Protocol("NO"), MailError.AuthFailed())) {
            fake.loadsSent.clear()
            fake.loadError = error
            vm.refresh()
            assertEquals(error.javaClass, (loadState as LoadState.Failed).error.javaClass)
            passTime(20_000)
            assertEquals(1, fake.loadsSent.size)
        }
    }

    @Test
    fun `a pull ends the wait, and one request goes out`() {
        openInbox()
        fake.loadError = MailError.Network()
        vm.refresh()
        fake.loadError = null
        RetryWaits.hurry()
        passTime(0)

        assertTrue("$loadState", loadState is LoadState.Loaded)
        assertEquals(2, fake.loadsSent.size)
    }

    @Test
    fun `without a network nothing is asked, and a network back in time is used`() {
        openInbox()
        online = false
        fake.loadError = MailError.Network()
        vm.refresh()
        passTime(4_000)
        assertEquals(1, fake.loadsSent.size)
        assertTrue("$loadState", loadState is LoadState.Loading)

        online = true
        fake.loadError = null
        passTime(5_000)
        assertTrue("$loadState", loadState is LoadState.Loaded)
        assertEquals("INBOX", fake.loadsSent[1])
    }

    @Test
    fun `without a network to the end, the dot turns red`() {
        openInbox()
        online = false
        fake.loadError = MailError.Network()
        vm.refresh()
        passTime(9_000)
        assertTrue(failed())
        assertEquals(1, fake.loadsSent.size)
    }

    @Test
    fun `a sign-out ends the retries, and says nothing`() {
        openInbox()
        fake.loadError = MailError.Network()
        vm.refresh()
        runBlocking { account.signOut(SignOutReason.MAIL) }
        passTime(20_000)

        assertEquals(1, fake.loadsSent.size)
        assertEquals(LoadState.Idle, loadState)
    }

    @Test
    fun `a page left is asked for no more, and says what failed`() {
        openInbox()
        vm.startPolling()
        fake.loadsSent.clear()
        fake.loadError = MailError.Network()
        vm.refresh()
        vm.stopPolling()
        passTime(20_000)

        assertEquals(1, fake.loadsSent.size)
        assertTrue(failed())
    }

    @Test
    fun `another folder tapped meanwhile ends the retries of the first`() {
        openInbox()
        fake.loadError = MailError.Network()
        vm.refresh()
        fake.loadError = null
        vm.selectFolder(FolderSelection.Real(SENT))
        passTime(20_000)

        assertEquals("the inbox once, then the other folder, the warm aside", 2, repo.marks.size)
        assertTrue("$loadState", loadState is LoadState.Loaded)
        assertEquals(listOf(3L), vm.state.value.displayed.map { it.uid })
    }

    /** All mail: what landed shows at once, and only the folder that was lost is asked for again. */
    @Test
    fun `a merged view shows the folders that answered while it asks for the one that did not`() {
        fake.folderLoadErrors[SENT] = MailError.Network()
        vm.load()
        assertEquals(listOf(2L, 1L), vm.state.value.displayed.map { it.uid }.sortedDescending())
        assertTrue("$loadState", loadState is LoadState.Loading)

        fake.folderLoadErrors.clear()
        passTime(1_000)

        assertTrue("$loadState", loadState is LoadState.Loaded)
        assertEquals(listOf("INBOX", SENT, SENT), fake.loadsSent.take(3))
        assertEquals(setOf(1L, 2L, 3L), vm.state.value.displayed.map { it.uid }.toSet())
    }

    /** Marks are writes: a retry leaves the ones that wait to the next hold ([WaitingMarks]). */
    @Test
    fun `a retry sends no mark`() {
        openInbox()
        fake.loadError = MailError.Network()
        vm.refresh()
        passTime(1_000)

        assertEquals(listOf(null, WaitingMarks.LEFT), repo.marks)
    }

    @Test
    fun `an older page is asked for again too, the list as it was meanwhile`() {
        fake.pageSize = 1
        openInbox()
        fake.loadError = MailError.Network()
        vm.loadMoreIfNeeded(vm.state.value.displayed.last())
        assertTrue(vm.state.value.isPaginating)
        assertTrue("$loadState", loadState is LoadState.Loaded)

        fake.loadError = null
        passTime(1_000)

        assertEquals(listOf(2L, 1L), vm.state.value.displayed.map { it.uid })
        assertTrue("$loadState", loadState is LoadState.Loaded)
    }

    @Test
    fun `a refresh out when its page is asked for again leaves one request at a time`() {
        openInbox()
        fake.loadError = MailError.Network()
        vm.refresh()
        fake.loadError = null
        val gate = CompletableDeferred<Unit>()
        fake.loadGate = gate
        passTime(20_000)
        assertEquals(1, fake.maxConcurrentLoads)
        gate.complete(Unit)
        assertTrue("$loadState", loadState is LoadState.Loaded)
    }

    private companion object {
        const val SENT = "寄件備份匣"
    }

    // --- one folder answered, another lost ------------------------------------------------------

    /** Only what the network took may come back by asking: an answer is never asked for twice. */
    @Test
    fun `a folder that answered busy is not asked again, and stays the failure once the lost one recovers`() {
        for (answer in listOf(MailError.ServerBusy(), MailError.Protocol("NO"))) {
            fake.folderLoadErrors["INBOX"] = answer
            fake.folderLoadErrors[SENT] = MailError.Network()
            fake.loadsSent.clear()
            vm.load()
            assertEquals(listOf("INBOX", SENT), fake.loadsSent)
            assertTrue("$loadState", loadState is LoadState.Loading)

            fake.folderLoadErrors.clear()
            passTime(1_000)

            // All mail's other folders, never asked after the lost connection, go with the lost one.
            val asked = listOf("INBOX", SENT, SENT, "草稿匣", "Moodle 課程討論區")
            assertEquals(asked, fake.loadsSent)
            assertEquals(answer.javaClass, (loadState as LoadState.Failed).error.javaClass)
            assertEquals("the folder that came back shows", listOf(3L), vm.state.value.displayed.map { it.uid })
            passTime(20_000)
            assertEquals(asked, fake.loadsSent)
        }
    }

    @Test
    fun `a folder that answered busy stays the failure when the lost one never comes back`() {
        fake.folderLoadErrors["INBOX"] = MailError.ServerBusy()
        fake.folderLoadErrors[SENT] = MailError.Network()
        vm.load()
        passTime(20_000)

        assertEquals(listOf("INBOX", SENT, SENT, SENT, SENT), fake.loadsSent)
        assertTrue("$loadState", (loadState as LoadState.Failed).error is MailError.ServerBusy)
    }

    /** What the account must hear of is never behind a busy folder. */
    @Test
    fun `a password refused as the lost folder is asked again is the failure, over a busy one`() {
        fake.folderLoadErrors["INBOX"] = MailError.ServerBusy()
        fake.folderLoadErrors[SENT] = MailError.Network()
        vm.load()
        fake.folderLoadErrors[SENT] = MailError.AuthFailed()
        passTime(20_000)

        assertEquals(listOf("INBOX", SENT, SENT), fake.loadsSent)
        assertTrue("$loadState", (loadState as LoadState.Failed).error is MailError.AuthFailed)
        assertTrue(account.authFailed.value)
    }

    @Test
    fun `an older page that answered busy is not asked again either, and stays the failure`() {
        fake.pageSize = 1
        fake.add(SENT, mailSummary(4))
        for (comesBack in listOf(true, false)) {
            vm.load()
            passTime(1_000)
            fake.loadsSent.clear()
            fake.folderLoadErrors["INBOX"] = MailError.ServerBusy()
            fake.folderLoadErrors[SENT] = MailError.Network()
            vm.loadMoreIfNeeded(vm.state.value.displayed.last())
            if (comesBack) fake.folderLoadErrors.clear()
            passTime(20_000)

            assertEquals(1, fake.loadsSent.count { it == "INBOX" })
            assertEquals(if (comesBack) 2 else 4, fake.loadsSent.count { it == SENT })
            assertTrue("$loadState", (loadState as LoadState.Failed).error is MailError.ServerBusy)
            fake.folderLoadErrors.clear()
        }
    }
}
