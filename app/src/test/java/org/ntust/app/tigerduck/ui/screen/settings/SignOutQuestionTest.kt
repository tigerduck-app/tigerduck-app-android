package org.ntust.app.tigerduck.ui.screen.settings

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.auth.session.AccountPlan
import org.ntust.app.tigerduck.auth.session.NoSchool
import org.ntust.app.tigerduck.auth.session.SchoolPlan
import org.ntust.app.tigerduck.auth.session.SignOutPlans
import org.ntust.app.tigerduck.auth.session.SignOutReason
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.util.bare
import org.ntust.app.tigerduck.util.set
import org.ntust.app.tigerduck.util.testSession
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** The question before the library's and School Mail's sign-out, as the school account's (tigerduck-app#1289). */
@OptIn(StartsAccountWork::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en")
class SignOutQuestionTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var signedIn by mutableStateOf(true)
    private var signOuts = 0
    private val account = testSession()
    private var studentId: String? = "B10000001"
    private val question = SignOutQuestion(account) { studentId }

    private fun show() = composeRule.setContent {
        SignOutQuestionDialog(question, TITLE, signedIn) { signOuts++ }
    }

    private fun ask() {
        composeRule.runOnIdle { question.ask() }
        composeRule.waitForIdle()
    }

    private fun title() = composeRule.onNodeWithText(TITLE)
    private fun button(id: Int) = composeRule.onNodeWithText(composeRule.activity.getString(id))

    @Test
    fun `it signs out only once the student says so`() {
        show()
        title().assertDoesNotExist()
        ask()
        title().assertExists()
        assertEquals(0, signOuts)

        button(R.string.action_cancel).performClick()
        composeRule.waitForIdle()
        title().assertDoesNotExist()
        assertEquals(0, signOuts)

        ask()
        button(R.string.action_sign_out).performClick()
        composeRule.waitForIdle()
        title().assertDoesNotExist()
        assertEquals(1, signOuts)
    }

    @Test
    fun `a second tap on the yes signs nobody else out`() {
        question.ask()
        repeat(2) { question.confirm { signOuts++ } }
        assertEquals(1, signOuts)
    }

    /** School Mail takes another student, or the same one's new password, with no sign-out between. */
    @Test
    fun `a yes for a sign-in that another has replaced signs nobody out`() {
        show()
        ask()
        account.signIns.end()
        account.signIns.open()
        button(R.string.action_sign_out).performClick()
        composeRule.waitForIdle()

        assertEquals(0, signOuts)
        title().assertDoesNotExist()
        ask()
        button(R.string.action_sign_out).performClick()
        assertEquals("asked anew", 1, signOuts)
    }

    /** The library's sign-in moves at a sign-out alone. */
    @Test
    fun `a yes for a library account that another has replaced signs nobody out`() {
        question.ask()
        studentId = "B10000002"
        question.confirm { signOuts++ }
        assertEquals(0, signOuts)
    }

    @Test
    fun `a question left behind for another account is not put to it`() {
        question.ask()
        account.signIns.end()
        account.signIns.open()
        show()
        title().assertDoesNotExist()
        composeRule.waitForIdle()
        assertFalse(question.isAsked)
    }

    @Test
    fun `the school's yes, too, is for the sign-in that was asked about alone`() {
        val school = testSession()
        val plans = SignOutPlans(
            school = object : SchoolPlan by NoSchool { override fun signOut(reason: SignOutReason) { signOuts++ } },
            mail = AccountPlan({ false }) {}, library = AccountPlan({ false }) {}, readLibraryAgain = {}, leaveDemoLibrary = {},
        )
        val viewModel = bare<SettingsViewModel>().also {
            it.set("_signOutConfirmation", MutableStateFlow<Set<SignOutLoss>?>(setOf(SignOutLoss.IMPORTED_CLASS_TABLES)))
            it.set("signOutPlans", plans)
            it.set("signOutAsked", school.current)
        }
        school.signIns.end()
        school.signIns.open()
        viewModel.confirmNtustSignOut()
        assertEquals(0, signOuts)

        viewModel.set("signOutAsked", school.current)
        viewModel.confirmNtustSignOut()
        assertEquals(1, signOuts)
    }

    @Test
    fun `an account that leaves meanwhile takes its question along`() {
        show()
        ask()
        signedIn = false
        composeRule.waitForIdle()
        title().assertDoesNotExist()

        signedIn = true
        composeRule.waitForIdle()
        assertFalse(question.isAsked)
        title().assertDoesNotExist()
        assertEquals(0, signOuts)
    }

    /** The screens' view models take the whole network stack, so where they sign out is read from the source. */
    @Test
    fun `every sign-out of the library or School Mail from a screen goes through the question`() {
        var dir = File("").absoluteFile
        while (!File(dir, UI).isDirectory) dir = dir.parentFile
        val calls = File(dir, UI).walk().filter { it.extension == "kt" }.flatMap { file ->
            file.readLines().filter { CALL.containsMatchIn(it) && !DECLARATION.containsMatchIn(it) }.map(String::trim)
        }.toList()

        // Each with its own account's question and title.
        val questions = listOf(
            Regex("""SignOutQuestionDialog\(signOut, .*settings_library_sign_out.* settings::logoutLibrary\)"""),
            Regex("""SignOutQuestionDialog\(sheets\.librarySignOut, .*settings_library_sign_out.* viewModel::logoutLibrary\)"""),
            Regex("""SignOutQuestionDialog\(sheets\.mailSignOut, .*settings_mail_sign_out.* mail::signOut\)"""),
        )
        assertEquals(calls.toString(), questions.size, calls.size)
        questions.forEach { assertEquals("$it", 1, calls.count(it::matches)) }
    }

    private companion object {
        const val TITLE = "Sign out of library"
        const val UI = "src/main/java/org/ntust/app/tigerduck/ui"
        val DECLARATION = Regex("""fun (logoutLibrary|signOut)\(\)""")
        val CALL = Regex("""logoutLibrary\b|\bmail(?:::|\.)signOut\b""")
    }
}
