package org.ntust.app.tigerduck.ui.screen.mail

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.auth.session.mailSignOutPlans
import org.ntust.app.tigerduck.mail.FakeDemoGate
import org.ntust.app.tigerduck.mail.FakeMailServer
import org.ntust.app.tigerduck.mail.FakeSchoolMailRepository
import org.ntust.app.tigerduck.mail.InMemoryCredentialStore
import org.ntust.app.tigerduck.mail.InMemoryMailStateStore
import org.ntust.app.tigerduck.mail.MailAccount
import org.ntust.app.tigerduck.mail.MailRoutes
import org.ntust.app.tigerduck.mail.MainDispatcherRule
import org.ntust.app.tigerduck.mail.RecordingNotifier
import org.ntust.app.tigerduck.mail.RecordingScheduler
import org.ntust.app.tigerduck.mail.SentCopyNotices
import org.ntust.app.tigerduck.mail.cancelAndJoinBlocking
import org.ntust.app.tigerduck.mail.mailSummary
import org.ntust.app.tigerduck.mail.model.MailBody
import org.ntust.app.tigerduck.mail.schoolMailSite
import org.ntust.app.tigerduck.mail.signInNow
import org.ntust.app.tigerduck.mail.smtp.SentCopy
import org.ntust.app.tigerduck.mail.store.HeldSendStore
import org.ntust.app.tigerduck.mail.store.MailCache
import org.ntust.app.tigerduck.mail.sync.ExactAlarmAccess
import org.ntust.app.tigerduck.mail.sync.MailChecker
import org.ntust.app.tigerduck.mail.testApplicationScope
import org.ntust.app.tigerduck.notification.SystemPermissions
import org.ntust.app.tigerduck.ui.navigation.LeaveGuard
import org.ntust.app.tigerduck.ui.navigation.composeFromMailList
import org.ntust.app.tigerduck.ui.navigation.mailComposeArguments
import org.ntust.app.tigerduck.ui.theme.TigerDuckAppTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * A mail answered from the list's own menu goes back to the list, so what became of its sent copy
 * is told there: the two screens over the app's own route between them.
 */
@RunWith(RobolectricTestRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
@Config(application = Application::class, qualifiers = "en-w400dp-h1200dp")
class SchoolMailListAnswerTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val appScope = testApplicationScope()

    @After
    fun stopTheAppScope() = appScope.cancelAndJoinBlocking()

    private val repo = FakeSchoolMailRepository()
    private lateinit var composer: SchoolMailComposeViewModel

    @Test
    fun `a forward from the list whose sent copy is missing says so on the list`() {
        repo.add("INBOX", mailSummary(1))
        repo.bodies[1] = MailBody(null, "line1", emptyList(), emptyMap())
        repo.sentCopy = SentCopy.NotAttempted
        val server = FakeMailServer()
        val state = InMemoryMailStateStore()
        val cache = MailCache(tmp.newFolder("cache"))
        val account = MailAccount(InMemoryCredentialStore(), state, server.factory(), cache,
            FakeDemoGate(), schoolMailSite(), RecordingScheduler(), RecordingNotifier(), appScope)
        assertNull(runBlocking { account.signIn("b10000001", "pw") })
        repo.currentSignIn = { account.signInNow }
        val notices = SentCopyNotices(account, appScope)
        val checker = MailChecker(account, state, server.factory(), RecordingNotifier(), cache) { 0L }
        val list = SchoolMailListViewModel(repo, account, checker, schoolMailSite(), { main.dispatcher.scheduler.currentTime }, notices)
        val noNtustAccount = object : NtustAccountSource {
            override val studentId: String? = null
            override val password: String? = null
        }
        val accountViewModel = MailAccountViewModel(account, schoolMailSite(), noNtustAccount, mailSignOutPlans(account))
        val settings = SchoolMailSettingsViewModel(
            state, RecordingScheduler(), ExactAlarmAccess { false }, account, SystemPermissions(RuntimeEnvironment.getApplication()),
        )
        composeRule.setContent {
            val nav = rememberNavController()
            TigerDuckAppTheme(darkTheme = false) {
                NavHost(nav, startDestination = MailRoutes.LIST) {
                    composable(MailRoutes.LIST) {
                        SchoolMailScreen(
                            browserPreference = "in_app", onOpenMessage = { _, _ -> }, onComposeFrom = nav::composeFromMailList, onCompose = {},
                            viewModel = list, accountViewModel = accountViewModel, settingsViewModel = settings, preview = { _, _ -> },
                        )
                    }
                    composable(MailRoutes.COMPOSE, arguments = mailComposeArguments) { entry ->
                        val vm = viewModel(entry) {
                            SchoolMailComposeViewModel(createSavedStateHandle(), repo, account, cache, { null }, notices, main.dispatcher,
                                HeldSendStore(File(tmp.root, "held"))).also { composer = it }
                        }
                        SchoolMailComposeScreen(onDone = { nav.popBackStack() }, leaveGuard = LeaveGuard(), viewModel = vm)
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("subject 1").performTouchInput { longClick() }
        composeRule.onNodeWithText("Forward").performClick()
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            composer.updateRecipients(SchoolMailComposeViewModel.RecipientSlot.TO) { RecipientField.of("a@x.tw") }
            composer.send(holdMs = 0)
        }
        composeRule.waitForIdle()

        assertEquals(1, repo.sent.size)
        composeRule.onNodeWithText("The mail was sent, but there's no Sent folder to keep a copy in.").assertExists()
    }
}
