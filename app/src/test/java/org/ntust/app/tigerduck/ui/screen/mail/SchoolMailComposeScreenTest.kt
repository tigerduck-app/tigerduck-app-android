package org.ntust.app.tigerduck.ui.screen.mail

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract.CommonDataKinds.Email
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.Density
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.SavedStateHandle
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.mail.ComposeMode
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
import org.ntust.app.tigerduck.mail.compose.DraftRecipients
import org.ntust.app.tigerduck.mail.mailSummary
import org.ntust.app.tigerduck.mail.model.MailBody
import org.ntust.app.tigerduck.mail.schoolMailSite
import org.ntust.app.tigerduck.mail.store.HeldSendStore
import org.ntust.app.tigerduck.mail.store.MailCache
import org.ntust.app.tigerduck.mail.testApplicationScope
import org.ntust.app.tigerduck.ui.navigation.LeaveGuard
import org.ntust.app.tigerduck.ui.theme.TigerDuckAppTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.fakes.RoboCursor
import java.io.File

/** The compose page as the student uses it, over the real view model: its rows, its attachments menu and every way to leave it. */
@RunWith(RobolectricTestRunner::class)
// A plain Application: the real one is a Hilt app these tests do not need. Tall enough for the whole page.
@Config(application = Application::class, qualifiers = "w400dp-h1200dp")
class SchoolMailComposeScreenTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val appScope = testApplicationScope()

    @After
    fun stopTheAppScope() = appScope.cancelAndJoinBlocking()

    private val repo = FakeSchoolMailRepository()
    private lateinit var vm: SchoolMailComposeViewModel
    private var left = 0
    private val leaveGuard = LeaveGuard()
    private val picks = HeldDispatcher()

    /** What the app picked from answers with; null for a pick called off. */
    private var answer: Uri? = null
    private val launched = mutableListOf<Intent>()
    private val registry = object : ActivityResultRegistry(), ActivityResultRegistryOwner {
        override val activityResultRegistry get() = this
        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            launched += contract.createIntent(composeRule.activity, input)
            dispatchResult(requestCode, if (answer == null) Activity.RESULT_CANCELED else Activity.RESULT_OK, Intent().setData(answer))
        }
    }

    private fun text(@StringRes id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private fun show(mode: ComposeMode = ComposeMode.NEW, folder: String = "", uid: Long = -1L, fontScale: Float = 1f, restoration: StateRestorationTester? = null) {
        val cache = MailCache(tmp.newFolder("cache"))
        val account = MailAccount(InMemoryCredentialStore(), InMemoryMailStateStore(), FakeMailServer().factory(), cache,
            FakeDemoGate(), schoolMailSite(), RecordingScheduler(), RecordingNotifier(), appScope)
        val reader = PickedAttachmentReader {
            ComposeAttachment("a", "a.txt", "text/plain", 2, ComposeAttachment.Source.Local { "hi".byteInputStream() })
        }
        vm = SchoolMailComposeViewModel(
            SavedStateHandle(mapOf("mode" to mode.name, "folder" to folder, "uid" to uid)),
            repo, account, cache, reader, SentCopyNotices(account, appScope), picks, HeldSendStore(File(tmp.root, "held")),
        )
        val content = @Composable {
            CompositionLocalProvider(
                LocalActivityResultRegistryOwner provides registry,
                LocalDensity provides Density(LocalDensity.current.density, fontScale),
            ) {
                TigerDuckAppTheme(darkTheme = false) {
                    SchoolMailComposeScreen(onDone = { left++ }, leaveGuard = leaveGuard, viewModel = vm)
                }
            }
        }
        if (restoration == null) composeRule.setContent(content) else restoration.setContent(content)
        composeRule.waitForIdle()
        settle()
    }

    /** Lets the view model's work off the main thread run. */
    private fun settle() {
        composeRule.runOnIdle { picks.drain() }
        composeRule.waitForIdle()
    }

    private fun showDraft() {
        repo.add("草稿匣", mailSummary(9, subject = "stored"))
        repo.bodies[9] = MailBody(null, "draft body", emptyList(), emptyMap())
        repo.draftRecipients[9] = DraftRecipients(listOf("a@x.tw", "wrong"), emptyList(), emptyList())
        show(ComposeMode.DRAFT, "草稿匣", 9)
    }

    /** The field a row titled [title] writes in. */
    private fun field(title: String) = composeRule.onNode(hasSetTextAction() and hasTitle(title))

    private fun hasTitle(title: String) = SemanticsMatcher("titled $title") { node ->
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == title }
    }

    private fun focus(title: String) {
        field(title).performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
    }

    private fun titleTop(title: String) =
        composeRule.onNode(hasText(title) and !hasSetTextAction(), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.topLeft

    private fun back() {
        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
    }

    private fun tap(@StringRes label: Int) {
        composeRule.onNodeWithText(text(label)).performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun `Cc and Bcc share a row that opens in Cc, and fold again once both are empty and another row is written in`() {
        show()
        repeat(2) {
            field("Bcc").assertDoesNotExist()
            focus("Cc/Bcc")
            field("Cc").assertIsFocused()
            focus("Bcc")
            field("Cc").assertExists()
            focus("Subject")
            field("Cc/Bcc").assertExists()
        }
        focus("Cc/Bcc")
        field("Cc").performTextInput("a@x.tw")
        focus("Message")
        field("Cc").assertExists()
        field("Bcc").assertExists()
        assertEquals(listOf("a@x.tw"), vm.state.value.cc.entries)
    }

    @Test
    fun `a row's title keeps its place whichever row is written in, and with something in it`() = titlesStayStill(1f)

    @Test
    fun `nor does it move at the largest text size`() = titlesStayStill(2f)

    private fun titlesStayStill(fontScale: Float) {
        show(fontScale = fontScale)
        focus("Cc/Bcc")
        val titles = listOf("To", "Cc", "Bcc", "Subject")
        val before = titles.map(::titleTop)
        field("Bcc").performTextInput("b")
        titles.forEach { title ->
            focus(title)
            assertEquals("with $title written in", before, titles.map(::titleTop))
        }
    }

    /** The link's page may only go over this one, which Back would show again, done with. */
    @Test
    fun `a link over a mail being written waits for the answer, and finds the page closed`() {
        showDraft()
        field("Subject").performTextInput("new ")
        var leftAtLink: Int? = null
        composeRule.runOnIdle { leaveGuard.leave { leftAtLink = left } }
        settle()
        assertEquals(null, leftAtLink)

        tap(R.string.school_mail_delete_draft)
        settle()
        assertEquals(1, leftAtLink)
        assertEquals("closed once", 1, left)
    }

    @Test
    fun `writing starts in To, and in the body of a reply`() {
        show()
        field("To").assertIsFocused()
    }

    @Test
    fun `a reply starts in its body`() {
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody(null, "line1", emptyList(), emptyMap())
        show(ComposeMode.REPLY, "INBOX", 5)
        field("Message").assertIsFocused()
        assertTrue(!vm.state.value.dirty)
    }

    @Test
    fun `a reply whose mail loads only on Retry starts in its body then`() {
        failsFirst()
        tap(R.string.action_retry)
        settle()
        field("Message").assertIsFocused()
    }

    @Test
    fun `but not over what was written while it had not loaded`() {
        failsFirst()
        field("Subject").performTextInput("mine")
        tap(R.string.action_retry)
        settle()
        field("Message").assertIsNotFocused()
        assertEquals("mine", vm.state.value.subject)
    }

    /** A reply whose mail did not load, and would now. */
    private fun failsFirst() {
        repo.add("INBOX", mailSummary(5))
        repo.bodyError = MailError.Network()
        show(ComposeMode.REPLY, "INBOX", 5)
        field("Message").assertIsNotFocused()
        repo.bodyError = null
        repo.bodies[5] = MailBody(null, "line1", emptyList(), emptyMap())
    }

    @Test
    fun `Send waits for someone to send to, and asks about a missing subject`() {
        show()
        composeRule.onNodeWithText(text(R.string.school_mail_send)).assertIsNotEnabled()
        field("To").performTextInput("not an address,")
        composeRule.onNodeWithText(text(R.string.school_mail_send)).assertIsNotEnabled()
        composeRule.runOnIdle { vm.updateRecipients(SchoolMailComposeViewModel.RecipientSlot.TO) { RecipientField.of("a@x.tw") } }
        composeRule.onNodeWithText(text(R.string.school_mail_send)).assertIsEnabled().performClick()
        composeRule.onNodeWithText(text(R.string.school_mail_empty_subject_title)).assertExists()
        tap(R.string.action_keep_editing)
        assertTrue(repo.sent.isEmpty())
    }

    // --- leaving -------------------------------------------------------------------------

    @Test
    fun `a changed draft can be left as it was stored`() {
        showDraft()
        field("Subject").performTextInput("new ")
        back()
        tap(R.string.action_discard_changes)

        assertEquals(1, left)
        assertTrue(repo.drafts.isEmpty() && repo.deleted.isEmpty() && repo.discardedDrafts.isEmpty())
    }

    @Test
    fun `deleting a changed draft moves the stored one to the Trash`() {
        showDraft()
        field("Subject").performTextInput("new ")
        back()
        tap(R.string.school_mail_delete_draft)
        settle()

        assertEquals(listOf("草稿匣" to 9L), repo.deleted)
        assertEquals(1, left)
    }

    @Test
    fun `without a Trash to move it to, the draft and the page stay`() {
        repo.refusesTrash = true
        showDraft()
        field("Subject").performTextInput("new ")
        back()
        tap(R.string.school_mail_delete_draft)
        settle()

        assertTrue(repo.deleted.isEmpty())
        assertEquals(0, left)
        assertTrue(vm.state.value.error is SchoolMailComposeViewModel.ComposeError.DraftFailed)
        assertTrue(!vm.state.value.sending)
    }

    @Test
    fun `a new mail offers no stored draft to go back to`() {
        show()
        field("Subject").performTextInput("new")
        back()
        composeRule.onNodeWithText(text(R.string.action_discard_changes)).assertDoesNotExist()
        tap(R.string.school_mail_delete_draft)
        assertEquals(1, left)
        assertTrue(repo.deleted.isEmpty())
    }

    @Test
    fun `a draft that never loaded is not offered to delete`() {
        repo.bodyError = MailError.Network()
        showDraft()
        field("Subject").performTextInput("new")
        back()
        composeRule.onNodeWithText(text(R.string.action_discard_changes)).assertExists()
        composeRule.onNodeWithText(text(R.string.school_mail_delete_draft)).assertDoesNotExist()
    }

    @Test
    fun `a reopened draft shows a recipient it cannot read, after the others`() {
        showDraft()
        composeRule.onNodeWithContentDescription("a@x.tw").assertExists()
        composeRule.onNodeWithContentDescription("wrong").assertExists()
    }

    // --- attachments ---------------------------------------------------------------------

    @Test
    fun `leaving while a file loads asks, and a save waits for it with the attachments menu off`() {
        show()
        composeRule.runOnIdle { vm.addPicked(listOf(Uri.EMPTY)) }
        back()
        tap(R.string.school_mail_save_draft)
        composeRule.onNodeWithContentDescription(text(R.string.school_mail_attachments)).assertIsNotEnabled()
        assertTrue(repo.drafts.isEmpty())
        settle()

        assertEquals(listOf("a.txt"), repo.drafts.single().first.attachments.map { it.fileName })
        assertEquals(1, left)
    }

    @Test
    fun `going back again calls off a save still waiting`() {
        show()
        composeRule.runOnIdle { vm.addPicked(listOf(Uri.EMPTY)) }
        back()
        tap(R.string.school_mail_save_draft)
        back()
        tap(R.string.action_keep_editing)
        settle()

        assertTrue(repo.drafts.isEmpty())
        assertEquals(0, left)
        composeRule.onNodeWithText("a.txt", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithContentDescription(text(R.string.school_mail_attachments)).assertIsEnabled()
    }

    @Test
    fun `the attachments menu picks files, which join the mail`() {
        answer = Uri.parse("content://files/a")
        show()
        composeRule.onNodeWithContentDescription(text(R.string.school_mail_attachments)).performClick()
        tap(R.string.school_mail_add_attachment)
        settle()

        assertEquals(Intent.ACTION_OPEN_DOCUMENT, launched.single().action)
        assertEquals(listOf("a.txt"), vm.state.value.attachments.map { it.fileName })
    }

    @Test
    fun `while a save waits for a file nothing can be changed, and a recipient half typed is not lost`() {
        show()
        field("To").performTextInput("Am")
        composeRule.runOnIdle { vm.addPicked(listOf(Uri.EMPTY)) }
        back()
        tap(R.string.school_mail_save_draft)
        // A field that takes no text has nothing to set it with.
        for (title in listOf("To", "Subject", "Message")) field(title).assertDoesNotExist()
        settle()

        assertTrue(repo.drafts.isEmpty())
        assertEquals(0, left)
        assertEquals(listOf("Am"), vm.state.value.to.entries)
        composeRule.onNodeWithContentDescription("Am").assertExists()
        field("Subject").assertIsEnabled()
    }

    // --- contacts ------------------------------------------------------------------------

    @Test
    fun `a contact with an address and no name is added by the address`() {
        show()
        pickContact(name = null)
        assertEquals(listOf("amy@x.tw"), vm.state.value.to.entries)
    }

    @Test
    fun `a contact still being read as the page is made anew is added all the same`() {
        val restoration = StateRestorationTester(composeRule)
        show(restoration = restoration)
        chooseContact("Amy Wang")
        assertTrue(vm.state.value.to.entries.isEmpty())
        restoration.emulateSavedInstanceStateRestore()
        settle()

        assertEquals(listOf("Amy Wang <amy@x.tw>"), vm.state.value.to.entries)
    }

    @Test
    fun `a contact picked while the last one is still read, and a visit called off, lose neither`() {
        show()
        chooseContact("Amy Wang")
        chooseContact("Bob Lin", "bob@x.tw", row = 8)
        answer = null
        composeRule.onAllNodesWithContentDescription(text(R.string.school_mail_add_contact))[0].performClick()
        settle()

        assertEquals(listOf("Amy Wang <amy@x.tw>", "Bob Lin <bob@x.tw>"), vm.state.value.to.entries)
    }

    @Test
    fun `while a contact is read the mail cannot be sent`() {
        show()
        field("To").performTextInput("b@x.tw,")
        composeRule.onNodeWithText(text(R.string.school_mail_send)).assertIsEnabled()
        chooseContact("Amy Wang")

        composeRule.onNodeWithText(text(R.string.school_mail_send)).assertIsNotEnabled()
        composeRule.runOnIdle { assertFalse(vm.requestSend()) }
        settle()

        composeRule.onNodeWithText(text(R.string.school_mail_send)).assertIsEnabled()
        assertEquals(listOf("b@x.tw", "Amy Wang <amy@x.tw>"), vm.state.value.to.entries)
    }

    @Test
    fun `a save asked for while a contact is read waits for it`() {
        show()
        chooseContact("Amy Wang")
        back()
        tap(R.string.school_mail_save_draft)
        assertTrue(repo.drafts.isEmpty())
        settle()

        assertEquals(listOf("amy@x.tw"), repo.drafts.single().first.to.map { it.address })
        assertEquals(1, left)
    }

    @Test
    fun `a save waiting for a contact that cannot be read is called off`() {
        show()
        field("To").performTextInput("b@x.tw,")
        chooseContact("Amy Wang", address = "")
        back()
        tap(R.string.school_mail_save_draft)
        settle()

        assertTrue(repo.drafts.isEmpty())
        assertEquals(0, left)
        field("Subject").assertIsEnabled()
    }

    @Test
    fun `a contact picked for Bcc arrives though the focus went on from the empty row`() {
        show()
        focus("Cc/Bcc")
        chooseContact("Amy Wang", button = 2)
        focus("Subject")
        settle()

        assertEquals(listOf("Amy Wang <amy@x.tw>"), vm.state.value.bcc.entries)
        field("Bcc").assertExists()
    }

    private fun contactRow(name: String?, address: String) = RoboCursor().apply {
        setColumnNames(listOf(Email.ADDRESS, Email.DISPLAY_NAME_PRIMARY))
        setResults(arrayOf(arrayOf<Any?>(address, name)))
    }

    /** Picks the contact in the contacts app, still to be read. */
    private fun chooseContact(name: String?, address: String = "amy@x.tw", row: Int = 7, button: Int = 0) {
        val contact = Uri.parse("content://com.android.contacts/data/$row")
        answer = contact
        shadowOf(composeRule.activity.contentResolver).setCursor(contact, contactRow(name, address))
        composeRule.onAllNodesWithContentDescription(text(R.string.school_mail_add_contact)).assertCountEquals(if (button > 1) 3 else 2)[button].performClick()
        composeRule.waitForIdle()
        assertEquals(Email.CONTENT_TYPE, launched.last().type)
    }

    private fun pickContact(name: String? = "Amy Wang") {
        chooseContact(name)
        settle()
    }

    @Test
    fun `a contact picked takes the place of the name half typed`() {
        show()
        field("To").performTextInput("b@x.tw, Am")
        pickContact()
        assertEquals(listOf("b@x.tw", "Amy Wang <amy@x.tw>"), vm.state.value.to.entries)
        field("To").assertIsFocused()
    }

    @Test
    fun `also when typing had left the field, which made a bubble of it`() {
        show()
        field("To").performTextInput("wrong, Am")
        focus("Subject")
        assertEquals(listOf("wrong", "Am"), vm.state.value.to.tokens.map { it.text })
        pickContact()
        assertEquals(listOf("wrong", "Amy Wang <amy@x.tw>"), vm.state.value.to.entries)
    }

    @Test
    fun `and when the keyboard's Next had finished it`() {
        show()
        field("To").performTextInput("wrong, Am")
        field("To").performImeAction()
        composeRule.waitForIdle()
        assertEquals(listOf("wrong", "Am"), vm.state.value.to.tokens.map { it.text })
        pickContact()
        assertEquals(listOf("wrong", "Amy Wang <amy@x.tw>"), vm.state.value.to.entries)
    }

    @Test
    fun `an address typed in full stays beside the contact picked`() {
        show()
        field("To").performTextInput("b@x.tw")
        pickContact()
        assertEquals(listOf("b@x.tw", "Amy Wang <amy@x.tw>"), vm.state.value.to.entries)
    }
}
