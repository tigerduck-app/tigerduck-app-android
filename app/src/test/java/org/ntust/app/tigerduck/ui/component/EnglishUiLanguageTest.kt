package org.ntust.app.tigerduck.ui.component

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A long course name is shortened in its middle where the screen is in English, and only there. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class EnglishUiLanguageTest {

    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun shown(): String {
        var shown = ""
        composeRule.setContent { shown = courseNameForDisplay("Introduction to Computer Programming", 12) }
        composeRule.waitForIdle()
        return shown
    }

    @Test
    @Config(qualifiers = "en")
    fun `in English a long name loses its middle`() {
        assertEquals("Introd…mming", shown())
    }

    @Test
    @Config(qualifiers = "zh-rTW")
    fun `in Chinese the name is left whole`() {
        assertEquals("Introduction to Computer Programming", shown())
    }
}
