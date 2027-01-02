package org.ntust.app.tigerduck.ui.screen.mail

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.auth.session.mailSignOutPlans
import org.ntust.app.tigerduck.mail.FakeDemoGate
import org.ntust.app.tigerduck.mail.FakeMailServer
import org.ntust.app.tigerduck.mail.InMemoryCredentialStore
import org.ntust.app.tigerduck.mail.InMemoryMailStateStore
import org.ntust.app.tigerduck.mail.MailAccount
import org.ntust.app.tigerduck.mail.MailError
import org.ntust.app.tigerduck.mail.MainDispatcherRule
import org.ntust.app.tigerduck.mail.RecordingNotifier
import org.ntust.app.tigerduck.mail.RecordingScheduler
import org.ntust.app.tigerduck.mail.cancelAndJoinBlocking
import org.ntust.app.tigerduck.mail.holdWorkersChangingIt
import org.ntust.app.tigerduck.mail.schoolMailSite
import org.ntust.app.tigerduck.mail.store.MailCache
import org.ntust.app.tigerduck.mail.testApplicationScope
import org.ntust.app.tigerduck.ui.screen.settings.MailLoginSheet
import org.ntust.app.tigerduck.ui.theme.TigerDuckAppTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch

/**
 * iOS ADR 0017 on screen: once the server rejects the NTUST password the sign-in offered, an
 * untouched password field empties, so Sign in waits for the student to type one, and opening
 * the sheet again does not offer it either. A password the student typed is theirs and stays.
 */
@RunWith(RobolectricTestRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
@Config(application = Application::class, qualifiers = "en")
class MailSignInRejectedPasswordTest {
    // Standard, so the view model's sign-in ends on the test's own thread, as on the app's main
    // thread. Unconfined, it ended on the worker that had answered it, and the test could read a
    // page that had not heard of it yet.
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val tmp = TemporaryFolder()

    private val server = FakeMailServer()
    private val appScope = testApplicationScope()

    private val testEnded = CountDownLatch(1)

    @After
    fun stopAppScope() {
        testEnded.countDown()
        appScope.cancelAndJoinBlocking()
    }

    /** Invented values: the NTUST account's password differs from the mailbox's "pw". */
    private object Ntust : NtustAccountSource {
        override val studentId = "b10000001"
        override val password = "sso-secret"
    }

    private val vm by lazy {
        val site = schoolMailSite()
        val account = MailAccount(
            InMemoryCredentialStore(), InMemoryMailStateStore(), server.factory(), MailCache(tmp.root),
            FakeDemoGate(), site, RecordingScheduler(), RecordingNotifier(), appScope,
        )
        MailAccountViewModel(account, site, Ntust, mailSignOutPlans(account))
    }

    private fun text(id: Int) = composeRule.activity.getString(id)

    private fun signInButton() = composeRule.onNode(hasText(text(R.string.action_sign_in)) and hasClickAction())

    private fun password() = composeRule.onNode(hasSetTextAction() and hasText(text(R.string.sign_in_password)))

    private fun show(page: @Composable () -> Unit) {
        vm.signingIn.holdWorkersChangingIt(until = testEnded)
        composeRule.setContent { TigerDuckAppTheme(darkTheme = false) { page() } }
    }

    private fun submitAndWaitForRejection() {
        signInButton().performClick()
        composeRule.waitUntil(5_000) {
            main.dispatcher.scheduler.advanceUntilIdle()
            !vm.signingIn.value && vm.error.value != null
        }
        composeRule.waitForIdle()
        assertTrue(vm.error.value is MailError.AuthFailed)
    }

    @Test
    fun `the Settings sheet empties an offered password the server rejected, and does not offer it again`() {
        var shown by mutableStateOf(true)
        show { if (shown) MailLoginSheet(vm, browserPreference = "") { shown = false } }
        signInButton().assertIsEnabled()

        submitAndWaitForRejection()
        signInButton().assertIsNotEnabled()

        shown = false
        composeRule.waitForIdle()
        shown = true
        composeRule.waitForIdle()
        signInButton().assertIsNotEnabled()
    }

    @Test
    fun `the Settings sheet keeps a typed password the server rejected`() {
        show { MailLoginSheet(vm, browserPreference = "") {} }
        password().performTextReplacement("typo")

        submitAndWaitForRejection()

        signInButton().assertIsEnabled()
    }

    /** The mail page's signed-out card, wired the way SchoolMailScreen wires it. */
    private fun showCard() = show {
        val signingIn by vm.signingIn.collectAsStateWithLifecycle()
        val error by vm.error.collectAsStateWithLifecycle()
        val prefill = vm.signInPrefill
        SchoolMailLoginCard(
            initialUsername = prefill.username,
            initialPassword = prefill.password,
            isLoggingIn = signingIn,
            error = error?.let { "rejected" },
            browserPreference = "",
            usernameLabel = "Student ID",
            uppercaseId = true,
            onSubmit = vm::signIn,
        )
    }

    @Test
    fun `the mail page's card empties an offered password the server rejected`() {
        showCard()
        signInButton().assertIsEnabled()

        submitAndWaitForRejection()

        signInButton().assertIsNotEnabled()
    }

    @Test
    fun `the mail page's card keeps a typed password the server rejected`() {
        showCard()
        password().performTextReplacement("typo")

        submitAndWaitForRejection()

        signInButton().assertIsEnabled()
    }
}
