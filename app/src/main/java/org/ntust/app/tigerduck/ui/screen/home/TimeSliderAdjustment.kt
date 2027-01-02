package org.ntust.app.tigerduck.ui.screen.home

import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import java.util.Date
import kotlin.math.ceil
import kotlin.math.floor

/**
 * The time slider's bar for TalkBack: [name], on [time], and adjustable, which TalkBack says how
 * to do and does from class to class. Its drag is out of TalkBack's reach, which keeps a swipe
 * for itself.
 *
 * The slider's value is the number of the start the time is at ([TimeSliderViewModel.startPosition]).
 */
internal fun Modifier.adjustableTime(viewModel: TimeSliderViewModel, name: String, time: String): Modifier = semantics {
    contentDescription = name
    stateDescription = time
    val starts = viewModel.starts()
    if (starts.isEmpty()) return@semantics
    progressBarRangeInfo = ProgressBarRangeInfo(
        current = viewModel.startPosition(starts),
        range = -0.5f..starts.size - 0.5f,
        // One step is one class.
        steps = starts.size - 1,
    )
    setProgress { viewModel.moveToStart(it) }
}

/** When something on the timeline starts, in order, two at once (衝堂) counted once. */
private fun TimeSliderViewModel.starts(): List<Date> = items.map { it.start }.distinct()

/** Where the time is among [starts]: on a class, its start's index, and past its end, half way to the next. */
private fun TimeSliderViewModel.startPosition(starts: List<Date>): Float {
    val last = starts.indexOfLast { it <= selectedTime }
    return if (items.any { it.isOn(selectedTime) }) last.toFloat() else last + 0.5f
}

/** Moves the time to the next start on the way to [position]; false where there is none that way. */
private fun TimeSliderViewModel.moveToStart(position: Float): Boolean {
    val starts = starts()
    if (starts.isEmpty()) return false
    val index = if (position > startPosition(starts)) floor(position) else ceil(position)
    val start = starts[index.toInt().coerceIn(starts.indices)]
    if (start == selectedTime) return false
    onDragStarted()
    selectedTime = start
    return true
}
