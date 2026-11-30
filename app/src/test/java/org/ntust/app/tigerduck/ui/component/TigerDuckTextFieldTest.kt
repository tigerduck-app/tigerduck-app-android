package org.ntust.app.tigerduck.ui.component

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.Dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The app's field knows how tall its pill is before it is laid out ([FieldDefaults.pillHeight]),
 * so its label and text are set in for that height from the first frame, with no jump once it is
 * measured, at the default text size and at a larger one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h800dp")
// Real text measurement: the legacy mode's stand-in fonts are not as tall as their line height.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TigerDuckTextFieldTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun assertPillHeightKnownBeforeLayout() {
        var predicted = Dp.Unspecified
        var labelHalf = Dp.Unspecified
        composeRule.setContent {
            val density = LocalDensity.current
            // A line of the field's text as it lays out: in proportion to its font, which a larger
            // text size grows less than the scale.
            val style = MaterialTheme.typography.bodyLarge
            predicted = FieldDefaults.pillHeight(with(density) { style.fontSize.toDp() * (style.lineHeight.value / style.fontSize.value) })
            labelHalf = with(density) { MaterialTheme.typography.bodySmall.lineHeight.toDp() } / 2
            MaterialTheme {
                TigerDuckTextField("B11300001", {}, label = { Text("Nickname") }, singleLine = true, shape = FieldShape, modifier = Modifier.fillMaxWidth())
            }
        }
        composeRule.waitForIdle()
        val field = composeRule.onNode(hasSetTextAction()).fetchSemanticsNode()
        // The field's node holds the room above the outline for the floated label.
        val outline = field.size.height / composeRule.density.density - labelHalf.value
        assertEquals(predicted.value, outline, 1f)
    }

    @Test
    fun `at the default text size`() = assertPillHeightKnownBeforeLayout()

    @Test
    @Config(fontScale = 2.0f)
    fun `at twice the text size`() = assertPillHeightKnownBeforeLayout()
}
