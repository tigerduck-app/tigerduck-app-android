package org.ntust.app.tigerduck.ui.screen.onboarding

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.util.JvmContext
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Play build's note on crash reports, on the privacy page shown again (#877): it is long, and
 * the page still has to be agreed to on a small phone with the largest text.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
// Real text measuring, so the text takes the room it takes.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PrivacyPageNoteTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val prefs = AppPreferences(JvmContext())
    private val state = PrivacyPageState(prefs) { true }

    @After fun resetText() = RuntimeEnvironment.setFontScale(1f)

    @Test @Config(qualifiers = "en-w320dp-h480dp") fun `it can be agreed to in English`() = agreeWithLargeText()

    @Test @Config(qualifiers = "de-w320dp-h480dp") fun `it can be agreed to in German`() = agreeWithLargeText()

    @Test @Config(qualifiers = "el-w320dp-h480dp") fun `it can be agreed to in Greek`() = agreeWithLargeText()

    @Test @Config(qualifiers = "ru-w320dp-h480dp") fun `it can be agreed to in Russian`() = agreeWithLargeText()

    private fun string(id: Int) = composeRule.activity.getString(id)

    private fun agreeWithLargeText() {
        RuntimeEnvironment.setFontScale(2f)
        composeRule.setContent {
            assertEquals("the text is drawn at twice its size", 2f, LocalDensity.current.fontScale)
            MaterialTheme { PrivacyPageAgain(state, initialAnalytics = false, onAnalyticsEnabled = {}) }
        }
        val note = string(R.string.onboarding_privacy_changed_crash_reports)
        composeRule.onNodeWithText(note).performScrollTo().assertIsDisplayed()
        assertWhole(note)

        for (box in 0..1) composeRule.onAllNodes(isToggleable())[box].performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithText(string(R.string.update_action_later)).performScrollTo().assertIsDisplayed()
        assertWhole(string(R.string.action_continue))
        composeRule.onNodeWithText(string(R.string.action_continue)).performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        composeRule.runOnIdle { assertEquals(PrivacyPageBuild.VERSION, prefs.privacyPageVersion) }
    }

    private fun assertWhole(text: String) {
        val layouts = mutableListOf<TextLayoutResult>()
        val _ = composeRule.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
            .config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
        assertFalse("cut off: $text", layouts.single().hasVisualOverflow)
    }
}
