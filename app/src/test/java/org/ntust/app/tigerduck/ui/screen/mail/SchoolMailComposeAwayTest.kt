package org.ntust.app.tigerduck.ui.screen.mail

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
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
import org.ntust.app.tigerduck.mail.SentCopyNotices
import org.ntust.app.tigerduck.mail.cancelAndJoinBlocking
import org.ntust.app.tigerduck.mail.schoolMailSite
import org.ntust.app.tigerduck.mail.store.HeldSendStore
import org.ntust.app.tigerduck.mail.store.MailCache
import org.ntust.app.tigerduck.mail.testApplicationScope
import org.ntust.app.tigerduck.ui.navigation.LeaveGuard
import org.ntust.app.tigerduck.ui.theme.TigerDuckAppTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** A mail being written as the app leaves the foreground, where the system may end it, is kept for the next start. */
@RunWith(RobolectricTestRunner::class)
// A plain Application: the real one is a Hilt app these tests do not need.
@Config(application = Application::class)
class SchoolMailComposeAwayTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val appScope = testApplicationScope()
    private val owner = "b10000001@mail.ntust.edu.tw"
    private val repo = FakeSchoolMailRepository()
    private val server = FakeMailServer().apply { passwords["B10000002"] = "pw" }
    private val root by lazy { File(tmp.root, "held") }
    private val store by lazy { HeldSendStore(root) }
    private lateinit var account: MailAccount
    private lateinit var vm: SchoolMailComposeViewModel

    @After
    fun stopTheAppScope() = appScope.cancelAndJoinBlocking()

    @Before
    fun setUp() {
        val cache = MailCache(tmp.newFolder("cache"))
        account = MailAccount(InMemoryCredentialStore(), InMemoryMailStateStore(), server.factory(), cache,
            FakeDemoGate(), schoolMailSite(), RecordingScheduler(), RecordingNotifier(), appScope,
            heldSends = store)
        assertNull(runBlocking { account.signIn("b10000001", "pw") })
        vm = SchoolMailComposeViewModel(
            SavedStateHandle(mapOf("mode" to "NEW", "folder" to "", "uid" to -1L, "to" to "amy@mail.ntust.edu.tw")),
            repo, account, cache, PickedAttachmentReader { null }, SentCopyNotices(account, appScope), main.dispatcher,
            store,
        )
        composeRule.setContent {
            TigerDuckAppTheme(darkTheme = false) {
                SchoolMailComposeScreen(onDone = {}, leaveGuard = LeaveGuard(), viewModel = vm)
            }
        }
    }

    /** The mail a start of the app after the system ended it finds. */
    private fun afterRestart() = HeldSendStore(root).orphan(owner)

    private fun goTo(state: Lifecycle.State) {
        composeRule.activityRule.scenario.moveToState(state)
        main.dispatcher.scheduler.runCurrent()
    }

    @Test
    fun `a mail half written is kept while the app is away, each time as it was left`() {
        composeRule.runOnIdle { vm.setBody("half a sentence") }
        assertNull(afterRestart())
        goTo(Lifecycle.State.CREATED)
        assertEquals("half a sentence", afterRestart()?.fields?.body)
        assertNull("nothing went out", afterRestart()?.sendingSinceMs)

        goTo(Lifecycle.State.RESUMED)
        assertNull("on screen again", afterRestart())
        composeRule.runOnIdle { vm.setBody("a sentence") }
        goTo(Lifecycle.State.CREATED)
        assertEquals("a sentence", afterRestart()?.fields?.body)
        assertTrue(repo.sent.isEmpty())
    }

    @Test
    fun `an untouched mail, and one discarded, leave nothing`() {
        goTo(Lifecycle.State.CREATED)
        assertNull(afterRestart())
        goTo(Lifecycle.State.RESUMED)
        composeRule.runOnIdle { vm.setBody("half a sentence") }
        goTo(Lifecycle.State.CREATED)
        goTo(Lifecycle.State.RESUMED)
        composeRule.runOnIdle { vm.discard() }
        goTo(Lifecycle.State.CREATED)
        assertNull(afterRestart())
    }

    @Test
    fun `a send that fails once the app is away is kept, unsent`() {
        repo.sendError = MailError.Network()
        composeRule.runOnIdle { vm.setBody("Hello"); vm.send() }
        goTo(Lifecycle.State.CREATED)
        assertEquals("Hello", afterRestart()?.fields?.body)
        assertNull(afterRestart()?.sendingSinceMs)
    }

    @Test
    fun `a send that goes out once the app is away leaves nothing`() {
        composeRule.runOnIdle { vm.setBody("Hello"); vm.send() }
        goTo(Lifecycle.State.CREATED)
        assertEquals(1, repo.sent.size)
        assertNull(afterRestart())
    }

    @Test
    fun `a mail saved as a draft after all leaves nothing`() {
        composeRule.runOnIdle { vm.setBody("half a sentence") }
        goTo(Lifecycle.State.CREATED)
        goTo(Lifecycle.State.RESUMED)
        composeRule.runOnIdle { vm.saveDraft() }
        assertTrue(vm.state.value.savedDraft)
        goTo(Lifecycle.State.CREATED)
        assertNothingKept()
    }

    /** Every file of it, as the store's directory shows, not only what a student could open. */
    private fun assertNothingKept() = composeRule.waitUntil(5_000) { root.listFiles().isNullOrEmpty() }

    private fun leavesWith(leaving: () -> Unit) {
        composeRule.runOnIdle { vm.setBody("half a sentence") }
        goTo(Lifecycle.State.CREATED)
        assertEquals("half a sentence", afterRestart()?.fields?.body)
        leaving()
        assertNothingKept()
        // Nor does the composer, were it still open, keep it again for whoever is signed in next.
        goTo(Lifecycle.State.RESUMED)
        goTo(Lifecycle.State.CREATED)
        assertNothingKept()
    }

    @Test
    fun `a mail kept goes at the sign-out`() = leavesWith { account.signOut(SignOutReason.MAIL) }

    @Test
    fun `a mail kept goes at a full reset`() = leavesWith { account.signOut(SignOutReason.FULL_RESET) }

    @Test
    fun `a mail kept is not the next student's`() = leavesWith { assertNull(runBlocking { account.signIn("b10000002", "pw") }) }
}
