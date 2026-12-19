package org.ntust.app.tigerduck.ui.screen.classtable.sharing

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

/**
 * Removing an imported class table asks 移除課表「name」？ with a Remove button, as iOS
 * (tigerduck-app#1216, app-translation#124): the class table goes, not a user.
 */
@RunWith(RobolectricTestRunner::class)
// A plain Application: the real one is a Hilt app these tests do not need.
@Config(application = Application::class)
class ImportedPersonDeleteDialogTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `removing an imported class table asks by its name and removes on Remove`() {
        val done = mutableListOf<String>()
        val person = ImportedPerson("wen", null, "Wen", Instant.EPOCH, null, emptyList())
        composeRule.setContent {
            MaterialTheme { ImportedPersonDeleteDialog(person, { done += "remove" }) { done += "dismiss" } }
        }
        val activity = composeRule.activity

        // The shared string is written with iOS's `%1$@`, which Android's own formatter rejects.
        composeRule.onNodeWithText(activity.getString(R.string.class_table_remove_confirm).replace("%1\$@", "Wen")).assertExists()
        // The name itself, so a translation that lost its placeholder can't pass by the same replace.
        composeRule.onNodeWithText("Wen", substring = true).assertExists()
        composeRule.onNodeWithText(activity.getString(R.string.action_remove)).performClick()

        assertEquals(listOf("remove"), done)
    }
}
