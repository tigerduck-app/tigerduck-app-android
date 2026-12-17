package org.ntust.app.tigerduck.ui.screen.announcements

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.TextUnit
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.ui.theme.TigerDuckAppTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A bulletin filter row's title reads at its chips' size, as the iPhone's 處室 and 類別 rows put both
 * at subheadline (tigerduck-app#1181).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en")
class BulletinFilterRowTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun fontSize(text: String): TextUnit {
        val node = composeRule.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        return layouts.single().layoutInput.style.fontSize
    }

    @Test
    fun `the row's title is as large as its chips`() {
        composeRule.setContent {
            TigerDuckAppTheme(darkTheme = false) {
                ChipRow(title = "Department", items = listOf("1" to "Library"), selected = emptySet(), onToggle = {})
            }
        }
        composeRule.waitForIdle()

        assertEquals(fontSize("Library"), fontSize("Department"))
    }
}
