package org.ntust.app.tigerduck.ui.component

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.model.NtustGradePoints
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The grade scale reads every letter whole, its points and its scores, at any text size (#1054). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en-rUS-w360dp-h700dp")
class GradeScaleButtonTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun opens(fontScale: Float) {
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) { MaterialTheme { GradeScaleButton() } }
        }
        composeRule.onNodeWithContentDescription("Grade scale").performClick()
        for (row in listOf("A+, 4.3, 90–100", "B-, 2.7, 70–72", "X, 0.0, 0")) {
            val shown = composeRule.onNodeWithContentDescription(row).performScrollTo().fetchSemanticsNode()
            assertTrue("$row is cut: ${shown.boundsInWindow} of ${shown.size}", shown.boundsInWindow.width >= shown.size.width - 1)
        }
    }

    @Test
    fun `the button opens the whole scale`() = opens(1f)

    @Test
    fun `at the largest text size too`() = opens(2f)

    @Test
    fun `the bands leave no score out`() {
        val scores = NtustGradePoints.bands.flatMap { it.scores }.sorted()
        assertEquals((0..100).toList(), scores)
    }
}
