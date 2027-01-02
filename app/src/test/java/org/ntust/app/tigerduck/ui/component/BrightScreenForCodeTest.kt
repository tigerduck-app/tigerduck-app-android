package org.ntust.app.tigerduck.ui.component

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The library page's code and the pairing code's sheet, which can be up at once. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class BrightScreenForCodeTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun brightness() = composeRule.runOnIdle { composeRule.activity.window.attributes.screenBrightness }

    @Test
    fun `the brightness comes back once the last code is gone, whichever went first`() {
        val own = brightness()
        var sheet by mutableStateOf(false)
        var page by mutableStateOf(false)
        composeRule.setContent {
            BrightScreenForCode(sheet)
            BrightScreenForCode(page)
        }
        assertEquals(own, brightness())

        sheet = true
        assertEquals(1f, brightness())
        page = true
        sheet = false
        assertEquals("the page still shows its code", 1f, brightness())
        page = false
        assertEquals(own, brightness())
    }
}
