package org.ntust.app.tigerduck.ui.screen.mail

import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
import org.ntust.app.tigerduck.mail.MailError
import org.ntust.app.tigerduck.mail.MainDispatcherRule
import org.ntust.app.tigerduck.mail.RecordingNotifier
import org.ntust.app.tigerduck.mail.RecordingScheduler
import org.ntust.app.tigerduck.mail.SentCopyNotices
import org.ntust.app.tigerduck.mail.cancelAndJoinBlocking
import org.ntust.app.tigerduck.mail.imap.SpecialFolder
import org.ntust.app.tigerduck.mail.mailSummary
import org.ntust.app.tigerduck.mail.model.MailBody
import org.ntust.app.tigerduck.mail.schoolMailSite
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

    private fun vm() = SchoolMailMessageViewModel(
        SavedStateHandle(mapOf("folder" to "INBOX", "uid" to 5L)), repo, account, notifier, cache, schoolMailSite(),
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
        assertNull(vm.state.value.folderKind)

        repo.foldersGate!!.complete(Unit)

        assertEquals(SpecialFolder.INBOX, vm.state.value.folderKind)
        assertEquals(serverTargets, vm.moveTargets())
        // Known to be the inbox's only now, its notification goes now: once.
        assertEquals(listOf(5L), notifier.cancelledUids)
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
        repo.foldersError = MailError.AuthFailed()
        repo.foldersAnswerGate!!.complete(Unit)

        assertNull(vm.state.value.folders)
        assertFalse("the old password's rejection marked the next sign-in rejected", account.authFailed.value)
    }
}
