package org.ntust.app.tigerduck.ui.component

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** The question before the library's and School Mail's sign-out, as the school account's (tigerduck-app#1289). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en")
class SignOutQuestionTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val restoration = StateRestorationTester(composeRule)
    private var signedIn by mutableStateOf(true)
    private var signOuts = 0
    private lateinit var question: SignOutQuestion

    private fun show() = restoration.setContent {
        question = rememberSignOutQuestion()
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
        val asked = SignOutQuestion(asked = true)
        repeat(2) { asked.confirm { signOuts++ } }
        assertEquals(1, signOuts)
    }

    @Test
    fun `it is still up after the page is made anew`() {
        show()
        ask()
        restoration.emulateSavedInstanceStateRestore()
        title().assertExists()
        button(R.string.action_sign_out).performClick()
        composeRule.waitForIdle()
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
            file.readLines().filter { line -> CALL.containsMatchIn(line) && "fun " !in line }.map { file.name to it.trim() }
        }.toList()

        assertEquals(listOf("LibraryMenu.kt", "SettingsAccountSection.kt", "SettingsAccountSection.kt"), calls.map { it.first }.sorted())
        assertEquals(emptyList<Any>(), calls.filterNot { "SignOutQuestionDialog(" in it.second })
    }

    private companion object {
        const val TITLE = "Sign out of library"
        const val UI = "src/main/java/org/ntust/app/tigerduck/ui"
        val CALL = Regex("""logoutLibrary\b|\bmail(?:::|\.)signOut\b""")
    }
}
