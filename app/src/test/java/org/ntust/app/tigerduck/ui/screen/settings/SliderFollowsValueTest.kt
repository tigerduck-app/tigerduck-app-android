package org.ntust.app.tigerduck.ui.screen.settings

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.preferences.DisplayScale
import org.ntust.app.tigerduck.ui.theme.TigerDuckAppTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A slider's thumb is where its screen's value is: a size changed from elsewhere, a preset chip
 * and a revert move it, and a drag still reaches the screen.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en-rUS-w411dp-h2400dp")
class SliderFollowsValueTest {

    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val isSlider = SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)

    private fun SemanticsNodeInteraction.thumb(): Float =
        composeRule.runOnIdle { fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current }

    @Test
    fun `a display size changed elsewhere moves its slider`() {
        var picked by mutableStateOf(DisplayScale.entries.associateWith { 1f })
        composeRule.setContent {
            TigerDuckAppTheme {
                DisplaySizeContent(picked, 1f, onCommit = { _, _ -> }, onStep = {}, onBack = {}, onNavigateToCourseNameSize = {})
            }
        }
        val slider = composeRule.onAllNodes(hasContentDescription("Display size") and isSlider)[0]
        assertEquals(DisplayScale.AppUi.stepIndex(1f).toFloat(), slider.thumb())

        composeRule.runOnIdle { picked = picked + (DisplayScale.AppUi to 0.85f) }

        assertEquals(DisplayScale.AppUi.stepIndex(0.85f).toFloat(), slider.thumb())
    }

    @Test
    fun `a preset, a revert and a drag move the vibration strength`() {
        var strength by mutableIntStateOf(40)
        val stored = mutableListOf<Int>()
        composeRule.setContent {
            TigerDuckAppTheme {
                ScenarioCard(
                    scenarioLabel = "Taps",
                    strength = strength,
                    durationMs = 20,
                    onStrengthChange = { stored += it },
                    onDurationChange = {},
                    onPreview = { _, _ -> },
                    onRevert = { strength = 70 },
                )
            }
        }
        val slider = composeRule.onAllNodes(isSlider)[0]
        assertEquals(40f, slider.thumb())

        // Subtle, the strength's own preset of 30.
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.haptic_preset_subtle)).performClick()
        assertEquals(30f, slider.thumb())

        composeRule.onNodeWithText(composeRule.activity.getString(R.string.vibration_settings_revert)).performClick()
        assertEquals(70f, slider.thumb())

        slider.performSemanticsAction(SemanticsActions.SetProgress) { val _ = it(25f) }
        assertEquals(25f, slider.thumb())
        assertEquals(listOf(30, 25), stored)
    }
}
