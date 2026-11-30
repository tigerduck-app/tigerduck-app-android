package org.ntust.app.tigerduck.ui.component

import androidx.compose.material3.SliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

/**
 * A [SliderState] whose thumb is where its screen's [value] is, as Material's value-taking
 * `Slider` kept its own: made again for other [steps] or another [valueRange], and set to [value]
 * at every composition, so a value changed elsewhere (a preset, a reset, a revert) moves the thumb.
 * A drag reaches the screen through the slider's `onValueChange`.
 */
@Composable
fun rememberHeldSliderState(value: Float, steps: Int, valueRange: ClosedFloatingPointRange<Float>): SliderState {
    val state = remember(steps, valueRange) { SliderState(value, steps, valueRange) }
    state.value = value
    return state
}
