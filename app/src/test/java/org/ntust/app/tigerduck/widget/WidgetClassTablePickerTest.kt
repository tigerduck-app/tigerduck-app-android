package org.ntust.app.tigerduck.widget

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.sharing.ImportedClassTables
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

/**
 * A Today or Week widget's picker, open while a pen pal list read turns a classmate into their pen
 * pal in place: the pick names the pairing's id, as the widgets already set to them now do
 * ([WidgetUpdater.followReplaced]), not the id that names no one any more.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class WidgetClassTablePickerTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `a classmate who becomes a pen pal while the picker is open is picked under the pairing's id`() {
        val copy = ImportedPerson("copy", "B11234567", "Ming", Instant.EPOCH, null, emptyList())
        val tables = MutableStateFlow(ImportedClassTables(listOf(copy)))
        val picked = mutableListOf<String?>()
        composeRule.setContent { WidgetClassTablePicker(tables, chosen = null, onChoose = { picked += it }, onBack = {}) }

        composeRule.runOnIdle { tables.value = ImportedClassTables(listOf(copy.copy(id = "pairing"))) }
        composeRule.onNodeWithText("Ming").performClick()

        assertEquals(listOf<String?>("pairing"), picked)
    }

    /** Each row is its person's: one that takes another's place under a press does not take the press with it. */
    @Test
    fun `a row pressed as someone else takes its place picks no one`() {
        val ming = ImportedPerson("ming", "B11234567", "Ming", Instant.EPOCH, null, emptyList())
        val jia = ImportedPerson("jia", "B11234568", "Jia", Instant.EPOCH, null, emptyList())
        val tables = MutableStateFlow(ImportedClassTables(listOf(ming)))
        val picked = mutableListOf<String?>()
        composeRule.setContent { WidgetClassTablePicker(tables, chosen = null, onChoose = { picked += it }, onBack = {}) }

        composeRule.onNodeWithText("Ming").performTouchInput { down(center) }
        composeRule.runOnIdle { tables.value = ImportedClassTables(listOf(jia)) }
        composeRule.waitForIdle()
        composeRule.onRoot().performTouchInput { up() }
        composeRule.waitForIdle()

        assertEquals(emptyList<String?>(), picked)
    }
}
