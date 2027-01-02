package org.ntust.app.tigerduck.ui.screen.mail

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.mail.ComposeMode
import org.ntust.app.tigerduck.mail.FakeDemoGate
import org.ntust.app.tigerduck.mail.FakeMailServer
import org.ntust.app.tigerduck.mail.InMemoryCredentialStore
import org.ntust.app.tigerduck.mail.InMemoryMailStateStore
import org.ntust.app.tigerduck.mail.MailAccount
import org.ntust.app.tigerduck.mail.MailRepository
import org.ntust.app.tigerduck.mail.MainDispatcherRule
import org.ntust.app.tigerduck.mail.RecordingNotifier
import org.ntust.app.tigerduck.mail.RecordingScheduler
import org.ntust.app.tigerduck.mail.SentCopyNotices
import org.ntust.app.tigerduck.mail.cancelAndJoinAllBlocking
import org.ntust.app.tigerduck.mail.compose.MessageBuilder
import org.ntust.app.tigerduck.mail.holdWorkersChangingIt
import org.ntust.app.tigerduck.mail.index.InMemoryMailSearchIndex
import org.ntust.app.tigerduck.mail.index.RecordingIndexScheduler
import org.ntust.app.tigerduck.mail.model.MailAttachment
import org.ntust.app.tigerduck.mail.model.MailBody
import org.ntust.app.tigerduck.mail.schoolMailSite
import org.ntust.app.tigerduck.mail.smtp.MailSender
import org.ntust.app.tigerduck.mail.smtp.MailTransport
import org.ntust.app.tigerduck.mail.store.HeldSendStore
import org.ntust.app.tigerduck.mail.store.MailCache
import org.ntust.app.tigerduck.mail.testApplicationScope
import org.ntust.app.tigerduck.ui.navigation.LeaveGuard
import org.ntust.app.tigerduck.ui.theme.TigerDuckAppTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CountDownLatch

/**
 * The drafts folder is made anew while a draft is open, so its UID names another one: the compose
 * page over the real repository, whose every try must leave that other draft alone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h1200dp")
class SchoolMailComposeStaleDraftTest {
    // Standard, so the view model runs on the test's own thread alone, in [waitFor], as on the
    // app's main thread. Unconfined, it ran on the worker that had answered it, and the test could
    // go back on a page that had not heard of it yet.
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val scopes = mutableListOf<CoroutineScope>(testApplicationScope())

    @After
    fun stopEverything() {
        testEnded.countDown()
        cancelAndJoinAllBlocking(scopes) { main.dispatcher.scheduler.advanceUntilIdle() }
    }

    private val server = FakeMailServer()
    private lateinit var vm: SchoolMailComposeViewModel
    private lateinit var repo: MailRepository
    private var left = 0
    private val testEnded = CountDownLatch(1)

    private fun drafts() = server.folders.getValue(DRAFTS).map { it.summary.subject }
    private fun text(@StringRes id: Int) = RuntimeEnvironment.getApplication().getString(id)
    private fun waitFor(done: () -> Boolean) = composeRule.waitUntil(10_000) { main.dispatcher.scheduler.advanceUntilIdle(); done() }

    /** Opens the mail "mine" of [folder] in [mode], after which the folder is made anew with "another" under its UID; with [relisted], the list has seen that already. */
    private fun openThenMakeAnew(mode: ComposeMode = ComposeMode.DRAFT, folder: String = DRAFTS, file: Boolean = false, relisted: Boolean = false) {
        val app = scopes.first()
        val cache = MailCache(tmp.newFolder("cache"))
        val state = InMemoryMailStateStore()
        val account = MailAccount(InMemoryCredentialStore(), state, server.factory(), cache, FakeDemoGate(), schoolMailSite(),
            RecordingScheduler(), RecordingNotifier(), app)
        repo = MailRepository(account, server.factory(), cache, state, MailSender(MessageBuilder(), MailTransport { _, _ -> }, pause = {}),
            MessageBuilder(), FakeDemoGate(), InMemoryMailSearchIndex(), RecordingIndexScheduler(), app)
        assertNull(runBlocking { account.signIn("b10000001", "pw") })
        val uid = server.deliver("mine", folder, body = MailBody(null, "x", if (file) listOf(MailAttachment("2", "a.pdf", "application/pdf", 12, null)) else emptyList(), emptyMap()))
        val _ = runBlocking { repo.loadPage(folder, null) }
        vm = SchoolMailComposeViewModel(
            SavedStateHandle(mapOf("mode" to mode.name, "folder" to folder, "uid" to uid)), repo, account, cache,
            PickedAttachmentReader { null }, SentCopyNotices(account, app), main.dispatcher, HeldSendStore(File(tmp.root, "held")),
        )
        scopes += vm.viewModelScope
        vm.state.holdWorkersChangingIt(until = testEnded)
        composeRule.setContent {
            TigerDuckAppTheme(darkTheme = false) { SchoolMailComposeScreen(onDone = { left++ }, leaveGuard = LeaveGuard(), viewModel = vm) }
        }
        waitFor { !vm.state.value.loading && vm.state.value.body.isNotEmpty() }

        server.uidValidity = 2
        server.folders.getValue(folder).clear()
        server.nextUid = uid
        assertEquals(uid, server.deliver("another", folder))
        if (relisted) { val _ = runBlocking { repo.loadPage(folder, null) } }
        composeRule.runOnIdle { vm.setSubject("changed") }
    }

    /** Leaves the page by [choice], and waits for what comes of it: closed, or an error, which is dismissed. */
    private fun leave(@StringRes choice: Int) {
        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.onNodeWithText(text(choice)).performClick()
        waitFor { !vm.state.value.sending && (left > 0 || vm.state.value.error != null) }
        if (left == 0) composeRule.onNodeWithText(text(R.string.action_got_it)).performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun `deleting it, tried twice, deletes no other draft`() {
        openThenMakeAnew()
        repeat(2) { if (left == 0) leave(R.string.school_mail_delete_draft) }

        assertEquals(listOf("another"), drafts())
        assertTrue(server.folders.getValue("回收筒").isEmpty())
        assertEquals("the page stays, saying it was not deleted", 0, left)
    }

    @Test
    fun `saving it keeps it beside the other draft, once`() {
        openThenMakeAnew(relisted = true)
        repeat(2) { if (left == 0) leave(R.string.school_mail_save_draft) }

        assertEquals(listOf("another", "changed"), drafts())
        assertEquals(1, left)
    }

    @Test
    fun `sending it after a delete that failed deletes no other draft`() {
        openThenMakeAnew()
        leave(R.string.school_mail_delete_draft)
        composeRule.runOnIdle {
            vm.updateRecipients(SchoolMailComposeViewModel.RecipientSlot.TO) { RecipientField.of("a@x.tw") }
            vm.send(holdMs = 0)
        }
        waitFor { left > 0 }

        assertEquals(listOf("another"), drafts())
    }

    @Test
    fun `a draft's file is not taken from the mail that has its UID now`() {
        openThenMakeAnew(file = true, relisted = true)
        repeat(2) { leave(R.string.school_mail_save_draft) }

        assertEquals(listOf("another"), drafts())
        assertEquals(0, left)
        assertEquals("the file stays named on the page", listOf("a.pdf"), vm.state.value.attachments.map { it.fileName })
    }

    @Test
    fun `nor is a forwarded mail's`() {
        openThenMakeAnew(ComposeMode.FORWARD, "INBOX", file = true, relisted = true)
        composeRule.runOnIdle {
            vm.updateRecipients(SchoolMailComposeViewModel.RecipientSlot.TO) { RecipientField.of("a@x.tw") }
            vm.send(holdMs = 0)
        }
        waitFor { !vm.state.value.sending && (left > 0 || vm.state.value.error != null) }

        assertEquals("it went out with another mail's file", 0, left)
        assertEquals(0, server.folders.getValue("寄件備份匣").size)
    }

    private companion object {
        const val DRAFTS = "草稿匣"
    }
}
