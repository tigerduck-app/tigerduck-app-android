package org.ntust.app.tigerduck.ui.screen.mail

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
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
import org.ntust.app.tigerduck.mail.SentCopyNotices
import org.ntust.app.tigerduck.mail.cancelAndJoinBlocking
import org.ntust.app.tigerduck.mail.imap.FolderSelection
import org.ntust.app.tigerduck.mail.imap.ResolvedFolders
import org.ntust.app.tigerduck.mail.imap.SpecialFolder
import org.ntust.app.tigerduck.mail.mailSummary
import org.ntust.app.tigerduck.mail.schoolMailSite
import org.ntust.app.tigerduck.mail.signInNow
import org.ntust.app.tigerduck.mail.store.MailCache
import org.ntust.app.tigerduck.mail.sync.MailChecker
import org.ntust.app.tigerduck.mail.testApplicationScope
import org.ntust.app.tigerduck.ui.screen.mail.SchoolMailListViewModel.LoadState
import java.time.Instant

/**
 * The list on a cold start with a slow network or none: it opens on the folders and pages the phone
 * kept, as Thunderbird's lists read the account's own store before the server answers, rather than
 * a spinner for as long as the folder list's LIST takes, and then "load failed" over mail that was
 * on the phone all along.
 */
class SchoolMailListColdStartTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val tmp = TemporaryFolder()

    private val server = FakeMailServer()
    private val state = InMemoryMailStateStore()
    private val repo = FakeSchoolMailRepository()
    private val appScope = testApplicationScope()
    private lateinit var account: MailAccount
    private lateinit var vm: SchoolMailListViewModel

    @After
    fun stopAppScope() = appScope.cancelAndJoinBlocking()

    @Before
    fun setUp() {
        account = MailAccount(InMemoryCredentialStore(), state, server.factory(), MailCache(tmp.root),
            FakeDemoGate(), schoolMailSite(), RecordingScheduler(), RecordingNotifier(), appScope)
        runBlocking { account.signIn("b10000001", "pw") }
        repo.currentSignIn = { account.signInNow }
        val checker = MailChecker(account, state, server.factory(), RecordingNotifier(), MailCache(tmp.root)) { 0L }
        vm = SchoolMailListViewModel(repo, account, checker, schoolMailSite(), { main.dispatcher.scheduler.currentTime },
            SentCopyNotices(account, CoroutineScope(main.dispatcher)))
        // The run before this one: the inbox and the sent folder on the phone, and the folders the
        // last LIST resolved.
        repo.add("INBOX", mail(1), mail(2))
        repo.add("寄件備份匣", mail(3))
        repo.cachePage("INBOX")
        repo.cachePage("寄件備份匣")
        repo.stored = repo.resolved
    }

    /** Newer the higher its UID, so All mail's date order is the UIDs' too. */
    private fun mail(uid: Long) = mailSummary(uid, sentAt = Instant.ofEpochSecond(uid))

    private val allChips = listOf(
        FolderSelection.AllMail, FolderSelection.Real("INBOX"), FolderSelection.Real("寄件備份匣"),
        FolderSelection.Real("草稿匣"), FolderSelection.Real("廣告信匣"), FolderSelection.Real("回收筒"),
    )

    @Test
    fun `with the folders on the phone, the cached rows show at once while the folder list is still out`() {
        repo.foldersGate = CompletableDeferred()
        vm.load()

        val s = vm.state.value
        assertEquals(allChips, s.chips.map { it.selection })
        assertEquals(FolderSelection.AllMail, s.selected)
        assertEquals(listOf("Moodle 課程討論區"), s.others)
        assertEquals(listOf(3L, 2L, 1L), s.displayed.map { it.uid })
        assertTrue("the refresh is still under way", s.loadState is LoadState.Loading)
        assertEquals("no page is asked for before the folder list", emptyList<String>(), repo.loadsSent)

        // The LIST answers as the phone had it: the server's pages follow, as they always did.
        repo.foldersGate!!.complete(Unit)
        assertTrue(vm.state.value.loadState is LoadState.Loaded)
        assertEquals(listOf("INBOX", "寄件備份匣", "草稿匣", "Moodle 課程討論區"), repo.loadsSent)
        assertEquals(listOf(3L, 2L, 1L), vm.state.value.displayed.map { it.uid })
    }

    @Test
    fun `a folder list that fails over the cached rows keeps them and says the refresh failed`() {
        repo.foldersError = MailError.Network()
        vm.load()

        val s = vm.state.value
        assertEquals(listOf(3L, 2L, 1L), s.displayed.map { it.uid })
        assertEquals(allChips, s.chips.map { it.selection })
        // The sync dot's failed state, over the rows; not the empty "couldn't load" page.
        assertTrue(s.loadState is LoadState.Failed)
        assertEquals("nothing more is asked of a server just found out of reach", emptyList<String>(), repo.loadsSent)
    }

    @Test
    fun `a pull after the folder list failed over the cached rows asks for the folder list again`() {
        repo.foldersError = MailError.Network()
        vm.load()
        repo.foldersError = null

        vm.refresh()

        assertEquals(2, repo.foldersSent)
        assertTrue(vm.state.value.loadState is LoadState.Loaded)
        assertEquals(listOf(3L, 2L, 1L), vm.state.value.displayed.map { it.uid })
    }

    @Test
    fun `with no folders on the phone, the list waits for the folder list as it always did`() {
        repo.stored = null
        repo.foldersGate = CompletableDeferred()
        vm.load()

        assertEquals(emptyList<SchoolMailListViewModel.FolderChip>(), vm.state.value.chips)
        assertEquals(emptyList<Long>(), vm.state.value.displayed.map { it.uid })
        assertTrue(vm.state.value.loadState is LoadState.Loading)

        repo.foldersGate!!.complete(Unit)
        assertEquals(allChips, vm.state.value.chips.map { it.selection })
        assertEquals(listOf(3L, 2L, 1L), vm.state.value.displayed.map { it.uid })
        assertTrue(vm.state.value.loadState is LoadState.Loaded)
    }

    @Test
    fun `with no folders on the phone, a failed folder list is the load's failure as it always was`() {
        repo.stored = null
        repo.foldersError = MailError.Network()
        vm.load()

        assertEquals(emptyList<SchoolMailListViewModel.FolderChip>(), vm.state.value.chips)
        assertEquals(emptyList<Long>(), vm.state.value.displayed.map { it.uid })
        assertTrue(vm.state.value.loadState is LoadState.Failed)
    }

    @Test
    fun `a folder list that differs from the phone's moves the chips, the selection and the rows with it`() {
        // The phone's list had the inbox alone; the server has the rest since.
        repo.stored = ResolvedFolders(mapOf(SpecialFolder.INBOX to "INBOX"), emptyList())
        repo.foldersGate = CompletableDeferred()
        vm.load()
        // Only the inbox: no All mail to merge, so the inbox is what opens.
        assertEquals(listOf(FolderSelection.Real("INBOX")), vm.state.value.chips.map { it.selection })
        assertEquals(FolderSelection.Real("INBOX"), vm.state.value.selected)
        assertEquals(listOf(2L, 1L), vm.state.value.displayed.map { it.uid })

        repo.foldersGate!!.complete(Unit)

        // The server's folders, All mail among them; the inbox the list opened on stays.
        assertEquals(allChips, vm.state.value.chips.map { it.selection })
        assertEquals(FolderSelection.Real("INBOX"), vm.state.value.selected)
        assertEquals(listOf("INBOX"), repo.loadsSent)
        assertTrue(vm.state.value.loadState is LoadState.Loaded)
    }

    @Test
    fun `a selection the server's folder list no longer has falls back to the inbox`() {
        repo.stored = ResolvedFolders(mapOf(SpecialFolder.INBOX to "INBOX"), listOf("舊資料夾"))
        repo.resolved = ResolvedFolders(mapOf(SpecialFolder.INBOX to "INBOX"), emptyList())
        repo.add("舊資料夾", mail(9))
        repo.cachePage("舊資料夾")
        repo.foldersGate = CompletableDeferred()
        vm.load()
        vm.selectFolder(FolderSelection.Real("舊資料夾"))
        assertEquals(listOf(9L), vm.state.value.displayed.map { it.uid })

        repo.foldersGate!!.complete(Unit)

        assertEquals(FolderSelection.Real("INBOX"), vm.state.value.selected)
        assertEquals("not a row of a folder that is gone", listOf(2L, 1L), vm.state.value.displayed.map { it.uid })
        assertTrue(vm.state.value.loadState is LoadState.Loaded)
    }

    @Test
    fun `a chip tapped while the folder list is out paints its cached rows, and its page follows the list`() {
        repo.foldersAnswerGate = CompletableDeferred()
        vm.load()
        assertEquals("the LIST is out", 1, repo.foldersSent)
        vm.selectFolder(FolderSelection.Real("寄件備份匣"))
        assertEquals(listOf(3L), vm.state.value.displayed.map { it.uid })
        assertEquals("no page before the folder list answers", emptyList<String>(), repo.loadsSent)

        repo.foldersAnswerGate!!.complete(Unit)

        assertEquals(listOf("寄件備份匣"), repo.loadsSent)
        assertEquals(FolderSelection.Real("寄件備份匣"), vm.state.value.selected)
        assertTrue(vm.state.value.loadState is LoadState.Loaded)
    }

    @Test
    fun `All mail tapped while the folder list is out is fetched for the folders the list answers with`() {
        // A load that got through, and the inbox picked; then the same student's password typed again.
        repo.stored = ResolvedFolders(repo.resolved.special, emptyList())
        repo.resolved = repo.stored!!
        vm.load()
        vm.selectFolder(FolderSelection.Real("INBOX"))
        runBlocking { account.signIn("b10000001", "pw") }
        repo.loadsSent.clear()
        // The server has a folder of the student's own since.
        repo.resolved = ResolvedFolders(repo.resolved.special, listOf("專題"))
        repo.foldersAnswerGate = CompletableDeferred()
        vm.loadIfNeeded()
        vm.selectFolder(FolderSelection.AllMail)

        repo.foldersAnswerGate!!.complete(Unit)

        assertEquals(listOf("INBOX", "寄件備份匣", "草稿匣", "專題"), repo.loadsSent)
        assertTrue(vm.state.value.loadState is LoadState.Loaded)
    }

    @Test
    fun `a chip tapped after the folder list failed paints its cached rows, asks for no page, and stays failed`() {
        repo.foldersError = MailError.Network()
        vm.load()

        vm.selectFolder(FolderSelection.Real("寄件備份匣"))

        assertEquals(listOf(3L), vm.state.value.displayed.map { it.uid })
        assertEquals(emptyList<String>(), repo.loadsSent)
        assertTrue(vm.state.value.loadState is LoadState.Failed)
    }

    @Test
    fun `no older page is asked for before the folder list answers`() {
        repo.pageSize = 1
        repo.cachePage("INBOX")
        repo.foldersAnswerGate = CompletableDeferred()
        vm.load()
        assertTrue(vm.state.value.cursors.isNotEmpty())

        vm.loadMoreIfNeeded(vm.state.value.displayed.last())

        assertEquals(emptyList<String>(), repo.loadsSent)
    }

    @Test
    fun `the minute's look after the folder list failed asks for the folder list again, quietly`() {
        repo.foldersError = MailError.Network()
        vm.load()
        vm.startPolling()

        main.dispatcher.scheduler.advanceTimeBy(SchoolMailListViewModel.POLL_MS + 1)

        assertEquals("no look at the inbox under folders the server never gave", 0, repo.statusCalls)
        assertNull(vm.state.value.actionError)
        assertEquals("the load's own LIST again", 2, repo.foldersSent)
        assertTrue(vm.state.value.loadState is LoadState.Failed)

        // The network back: the next minute's LIST answers, and the list loads.
        repo.foldersError = null
        main.dispatcher.scheduler.advanceTimeBy(SchoolMailListViewModel.POLL_MS)

        assertTrue(vm.state.value.loadState is LoadState.Loaded)
        vm.stopPolling()
    }

    @Test
    fun `folders read from the phone for a student who has left are not shown`() {
        repo.storedGate = CompletableDeferred()
        vm.load()
        // Another student signs in over this one, the disk read still out: no sign-out resets the screen.
        server.passwords["B10000002"] = "pw"
        runBlocking { account.signIn("b10000002", "pw") }
        repo.storedGate!!.complete(Unit)

        assertEquals(emptyList<SchoolMailListViewModel.FolderChip>(), vm.state.value.chips)
        assertEquals(emptyList<Long>(), vm.state.value.displayed.map { it.uid })
        assertEquals(0, repo.foldersSent)
        assertTrue(vm.state.value.loadState !is LoadState.Loading)
    }

    @Test
    fun `the minute's look asks for a first folder list that failed with nothing on the phone again`() {
        repo.stored = null
        repo.foldersError = MailError.Network()
        vm.load()
        assertEquals(emptyList<SchoolMailListViewModel.FolderChip>(), vm.state.value.chips)
        vm.startPolling()

        repo.foldersError = null
        main.dispatcher.scheduler.advanceTimeBy(SchoolMailListViewModel.POLL_MS + 1)

        assertEquals(2, repo.foldersSent)
        assertTrue(vm.state.value.loadState is LoadState.Loaded)
        assertEquals(listOf(3L, 2L, 1L), vm.state.value.displayed.map { it.uid })
        vm.stopPolling()
    }

    @Test
    fun `an older page asked for before the folder list answered is asked for once it has`() {
        repo.pageSize = 1
        repo.cachePage("INBOX")
        repo.foldersAnswerGate = CompletableDeferred()
        vm.load()
        val last = vm.state.value.displayed.last()
        vm.loadMoreIfNeeded(last)
        assertEquals(emptyList<String>(), repo.loadsSent)

        repo.foldersAnswerGate!!.complete(Unit)

        // The first pages, then the older inbox page the end of the list asked for: the same last row,
        // which the screen does not ask about twice.
        assertEquals(2, repo.loadsSent.count { it == "INBOX" })
        assertEquals(listOf(3L, 2L, 1L), vm.state.value.displayed.map { it.uid })
    }
}
