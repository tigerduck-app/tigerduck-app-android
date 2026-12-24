package org.ntust.app.tigerduck.ui.screen.mail

import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.ntust.app.tigerduck.auth.session.SignOutReason
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.mail.FakeDemoGate
import org.ntust.app.tigerduck.mail.FakeMailServer
import org.ntust.app.tigerduck.mail.FakeSchoolMailRepository
import org.ntust.app.tigerduck.mail.InMemoryCredentialStore
import org.ntust.app.tigerduck.mail.InMemoryMailStateStore
import org.ntust.app.tigerduck.mail.MailAccount
import org.ntust.app.tigerduck.mail.MailBodyImages
import org.ntust.app.tigerduck.mail.MailChange
import org.ntust.app.tigerduck.mail.MailError
import org.ntust.app.tigerduck.mail.MainDispatcherRule
import org.ntust.app.tigerduck.mail.RecordingNotifier
import org.ntust.app.tigerduck.mail.RecordingScheduler
import org.ntust.app.tigerduck.mail.SentCopyNotices
import org.ntust.app.tigerduck.mail.cancelAndJoinBlocking
import org.ntust.app.tigerduck.mail.imap.SpecialFolder
import org.ntust.app.tigerduck.mail.mailSummary
import org.ntust.app.tigerduck.mail.model.MailBody
import org.ntust.app.tigerduck.mail.notify.MailNotifier
import org.ntust.app.tigerduck.mail.schoolMailSite
import org.ntust.app.tigerduck.mail.signInNow
import org.ntust.app.tigerduck.mail.store.MailCache
import org.ntust.app.tigerduck.mail.testApplicationScope
import org.ntust.app.tigerduck.ui.screen.mail.SchoolMailMessageViewModel.Content
import org.ntust.app.tigerduck.util.JvmContext

/**
 * The open mail's folders: the phone's at once, the server's once the mail is in hand. The folder
 * list used to go out ahead of the mail, so a cold start with a slow network or none could not open
 * a mail the phone had whole.
 */
class SchoolMailMessageFoldersTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val tmp = TemporaryFolder()

    private val appScope = testApplicationScope()

    @After
    fun stopTheAppScope() = appScope.cancelAndJoinBlocking()

    private val repo = FakeSchoolMailRepository()
    private val notifier = RecordingNotifier()
    private lateinit var account: MailAccount
    private lateinit var cache: MailCache

    @Before
    fun setUp() {
        cache = MailCache(tmp.newFolder("cache"))
        account = MailAccount(InMemoryCredentialStore(), InMemoryMailStateStore(), FakeMailServer().factory(), cache,
            FakeDemoGate(), schoolMailSite(), RecordingScheduler(), RecordingNotifier(), appScope)
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody(null, "hello", emptyList(), emptyMap())
    }

    private fun vm(notifier: MailNotifier = this.notifier, folder: String = "INBOX", uid: Long = 5L) = SchoolMailMessageViewModel(
        SavedStateHandle(mapOf("folder" to folder, "uid" to uid)), repo, account, notifier, cache, schoolMailSite(),
        SentCopyNotices(account, appScope), main.dispatcher, MailBodyImages({ error("no fetch here") }, cache, main.dispatcher),
        AppPreferences(JvmContext()).mailTextSize,
    )

    private val serverTargets = listOf("寄件備份匣", "草稿匣", "廣告信匣", "回收筒", "Moodle 課程討論區")

    @Test
    fun `the mail opens while the folder list is still out, and takes its folders once it answers`() {
        repo.foldersGate = CompletableDeferred()
        val vm = vm()
        vm.load()

        assertTrue(vm.state.value.content is Content.Ready)
        assertEquals("nowhere to move it yet", emptyList<String>(), vm.moveTargets())
        // The inbox by its name, and its notification goes as the mail shows.
        assertEquals(SpecialFolder.INBOX, vm.state.value.folderKind)
        assertEquals(listOf(5L), notifier.cancelledUids)

        repo.foldersGate!!.complete(Unit)

        assertEquals(SpecialFolder.INBOX, vm.state.value.folderKind)
        assertEquals(serverTargets, vm.moveTargets())
        assertEquals("once", listOf(5L), notifier.cancelledUids)
    }

    @Test
    fun `the folders the phone kept are there at once, and the notification goes once`() {
        repo.stored = repo.resolved
        repo.foldersGate = CompletableDeferred()
        val vm = vm()
        vm.load()

        assertEquals(SpecialFolder.INBOX, vm.state.value.folderKind)
        assertEquals(serverTargets, vm.moveTargets())
        assertEquals(listOf(5L), notifier.cancelledUids)

        repo.foldersGate!!.complete(Unit)
        assertEquals(listOf(5L), notifier.cancelledUids)
    }

    @Test
    fun `a folder list that fails leaves the mail open on the phone's folders, with no error of its own`() {
        repo.stored = repo.resolved
        repo.foldersError = MailError.Network()
        val vm = vm()
        vm.load()

        assertTrue(vm.state.value.content is Content.Ready)
        assertEquals(serverTargets, vm.moveTargets())
        assertNull(vm.state.value.actionError)
    }

    @Test
    fun `a rejected password the folder list meets after the mail opened still reaches the account`() {
        repo.foldersError = MailError.AuthFailed()
        val vm = vm()
        vm.load()

        assertTrue(vm.state.value.content is Content.Ready)
        assertTrue(account.authFailed.value)
    }

    @Test
    fun `a folder list that answers after the account left is not the mail's`() {
        repo.foldersAnswerGate = CompletableDeferred()
        val vm = vm()
        vm.load()
        account.signOut(SignOutReason.MAIL)
        repo.foldersAnswerGate!!.complete(Unit)

        assertNull(vm.state.value.folders)
    }

    @Test
    fun `a rejected password the folder list meets after the account left is not the next sign-in's`() {
        repo.foldersAnswerGate = CompletableDeferred()
        val vm = vm()
        vm.load()
        account.signOut(SignOutReason.MAIL)
        repo.foldersError = MailError.AuthFailed()
        repo.foldersAnswerGate!!.complete(Unit)

        assertNull(vm.state.value.folders)
        assertFalse("the old password's rejection marked the next sign-in rejected", account.authFailed.value)
    }

    @Test
    fun `the inbox mail's notification goes only once the mail is on screen`() {
        var shownAtCancel: Boolean? = null
        lateinit var vm: SchoolMailMessageViewModel
        val watching = object : MailNotifier by notifier {
            override fun cancelMessage(uid: Long) {
                shownAtCancel = vm.state.value.content is Content.Ready
                notifier.cancelMessage(uid)
            }
        }
        vm = vm(watching)
        vm.load()

        assertEquals(listOf(5L), notifier.cancelledUids)
        assertEquals(true, shownAtCancel)
    }

    @Test
    fun `a mail whose account left while it loaded shows nothing of it, marks nothing, and closes`() {
        repo.onBody = { account.signOut(SignOutReason.MAIL) }
        val vm = vm()
        vm.load()

        assertFalse(vm.state.value.content is Content.Ready)
        assertTrue(vm.state.value.closed)
        assertEquals(emptyList<Any>(), repo.seenCalls)
        assertEquals(emptyList<Long>(), notifier.cancelledUids)
    }

    @Test
    fun `an open mail whose account leaves is emptied and closed`() {
        val vm = vm()
        vm.load()
        assertTrue(vm.state.value.content is Content.Ready)

        account.signOut(SignOutReason.MAIL)

        assertFalse(vm.state.value.content is Content.Ready)
        assertNull(vm.state.value.folders)
        assertTrue(vm.state.value.closed)
    }

    @Test
    fun `folders read from the phone after the account left are not the mail's`() {
        repo.stored = repo.resolved
        repo.storedGate = CompletableDeferred()
        val vm = vm()
        vm.load()
        account.signOut(SignOutReason.MAIL)
        repo.storedGate!!.complete(Unit)

        assertNull(vm.state.value.folders)
    }

    @Test
    fun `Retry starts from no folders, not the ones the failed load had`() {
        repo.stored = repo.resolved
        repo.bodyError = MailError.Network()
        val vm = vm()
        vm.load()
        assertTrue(vm.state.value.content is Content.Failed)
        assertEquals(serverTargets, vm.moveTargets())

        repo.stored = null
        repo.bodyError = null
        repo.foldersGate = CompletableDeferred()
        vm.load()

        assertTrue(vm.state.value.content is Content.Ready)
        assertNull(vm.state.value.folders)
    }

    @Test
    fun `a draft opened before any folder list is known is known as a draft by its name`() {
        repo.add("草稿匣", mailSummary(7))
        repo.bodies[7] = MailBody(null, "draft", emptyList(), emptyMap())
        repo.foldersGate = CompletableDeferred()
        val vm = vm(folder = "草稿匣", uid = 7)
        vm.load()

        assertTrue(vm.state.value.content is Content.Ready)
        assertEquals(SpecialFolder.DRAFTS, vm.state.value.folderKind)
    }

    @Test
    fun `a read-back after the same student typed the password again reaches the open mail`() {
        assertNull(runBlocking { account.signIn("b10000001", "pw") })
        val vm = vm()
        vm.load()
        assertTrue((vm.state.value.content as Content.Ready).summary.flags.seen)

        assertNull(runBlocking { account.signIn("b10000001", "pw") })
        repo.tell(MailChange.Seen("INBOX", 5, false, account.signInNow))

        assertFalse("as the server has it", (vm.state.value.content as Content.Ready).summary.flags.seen)
    }

    @Test
    fun `a refused mark of the open mail shows the usual error, and another mail's does not`() {
        assertNull(runBlocking { account.signIn("b10000001", "pw") })
        val vm = vm()
        vm.load()

        repo.tell(MailChange.Refused("INBOX", setOf(6L), account.signInNow))
        assertNull(vm.state.value.actionError)

        repo.tell(MailChange.Refused("INBOX", setOf(5L), account.signInNow))
        assertTrue(vm.state.value.actionError is MailError.Protocol)
    }

    @Test
    fun `a closed reader asks for no source`() {
        val vm = vm()
        vm.load()
        account.signOut(SignOutReason.MAIL)
        assertTrue(vm.state.value.closed)

        vm.selectMode(SchoolMailMessageViewModel.ViewMode.SOURCE)

        assertEquals(0, repo.rawSourceCalls)
        assertNull(vm.state.value.source)
        assertNull(vm.state.value.sourceError)
    }

    @Test
    fun `a source that lands after the account left does not fill the closed reader`() {
        val vm = vm()
        vm.load()
        repo.onRawSource = { account.signOut(SignOutReason.MAIL) }

        vm.selectMode(SchoolMailMessageViewModel.ViewMode.SOURCE)

        assertTrue(vm.state.value.closed)
        assertNull(vm.state.value.source)
        assertNull(vm.state.value.sourceError)
    }

    @Test
    fun `a source read across the same student's password typed again is read again under the next sign-in`() {
        assertNull(runBlocking { account.signIn("b10000001", "pw") })
        val vm = vm()
        vm.load()
        repo.onRawSource = {
            repo.onRawSource = null
            assertNull(runBlocking { account.signIn("b10000001", "pw") })
        }

        vm.selectMode(SchoolMailMessageViewModel.ViewMode.SOURCE)

        assertEquals(2, repo.rawSourceCalls)
        assertNotNull(vm.state.value.source)
        assertNull(vm.state.value.sourceError)
    }

    @Test
    fun `a source whose read is let go twice shows no error`() {
        assertNull(runBlocking { account.signIn("b10000001", "pw") })
        val vm = vm()
        vm.load()
        repo.onRawSource = { assertNull(runBlocking { account.signIn("b10000001", "pw") }) }

        vm.selectMode(SchoolMailMessageViewModel.ViewMode.SOURCE)

        assertEquals("read again once, not more", 2, repo.rawSourceCalls)
        assertNull(vm.state.value.source)
        assertNull(vm.state.value.sourceError)
        assertFalse(vm.state.value.sourceLoading)
        assertEquals("back on the view before, not a blank source", SchoolMailMessageViewModel.ViewMode.PLAIN, vm.state.value.mode)
    }

    @Test
    fun `the reader follows the same student's next sign-in after a password typed again`() {
        assertNull(runBlocking { account.signIn("b10000001", "pw") })
        val reader = OpenMailReader(CoroutineScope(StandardTestDispatcher()), account) {}
        val opened = reader.signIn()

        assertNull(runBlocking { account.signIn("b10000001", "pw") })

        assertSame(account.signInNow, reader.signIn())
        assertFalse(opened.isCurrent)
    }
}
