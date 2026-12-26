package org.ntust.app.tigerduck.ui.screen.classtable.sharing

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextClearance
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

/** A rename starts at the end of the name it edits, and the keyboard's own Done saves it, as Save does. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ImportedPersonRenameDialogTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val saved = mutableListOf<String>()

    private fun field() = composeRule.onNode(hasSetTextAction())

    @Test
    fun `what is typed goes after the nickname, and Done saves it`() {
        val person = ImportedPerson("bee", "B11300009", "BeeNick", Instant.EPOCH, null, emptyList())
        composeRule.setContent { MaterialTheme { ImportedPersonRenameDialog(person, { saved += it }) {} } }

        field().performTextInput("X")
        field().performImeAction()

        assertEquals(listOf("BeeNickX"), saved)
    }

    @Test
    fun `Done saves nothing that Save would not`() {
        // No student ID and no name: a blank nickname has no default to stand for it.
        val person = ImportedPerson("wen", null, "Wen", Instant.EPOCH, null, emptyList())
        composeRule.setContent { MaterialTheme { ImportedPersonRenameDialog(person, { saved += it }) {} } }

        field().performTextClearance()
        field().performImeAction()

        assertEquals(emptyList<String>(), saved)
    }

    @Test
    fun `the student's own nickname is edited the same way`() {
        composeRule.setContent { MaterialTheme { OwnNicknameDialog("Me", "B11300000", { saved += it }) {} } }

        field().performTextInput("!")
        field().performImeAction()

        assertEquals(listOf("Me!"), saved)
    }
}
