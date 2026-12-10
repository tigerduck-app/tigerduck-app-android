package org.ntust.app.tigerduck.ui.component

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * For a field in [sheetState]'s sheet: the sheet comes up in full as the field takes focus, and
 * again as the keyboard comes back while it has it. The keyboard covers about half the screen, so
 * a sheet left at half height would hide the field's results under it, or the field itself. A drag
 * back down while typing is left alone.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun rememberExpandOnKeyboard(sheetState: DetentSheetState): Modifier {
    var focused by remember { mutableStateOf(false) }
    val keyboard = WindowInsets.isImeVisible
    // Each rise runs to its end apart from the effects that start it: the keyboard put away, or the
    // focus lost, as the sheet comes up would otherwise stop it between its heights.
    val scope = rememberCoroutineScope()
    LaunchedEffect(focused) { if (focused) scope.launch { expandOnceLaidOut(sheetState) } }
    // Only as the keyboard comes up: one put away leaves the sheet where it is.
    LaunchedEffect(keyboard) { if (keyboard && focused) scope.launch { expandOnceLaidOut(sheetState) } }
    return remember { Modifier.onFocusChanged { focused = it.isFocused } }
}

/**
 * A field focused as its sheet opens waits for the sheet to be laid out. A sheet on its way out
 * stays on its way: a keyboard slow to come up after a tap outside doesn't call it back.
 */
private suspend fun expandOnceLaidOut(sheetState: DetentSheetState) {
    snapshotFlow { sheetState.offset.isNaN() }.first { !it }
    if (sheetState.hasShown && sheetState.targetValue == DetentSheetValue.Hidden) return
    sheetState.expand()
}
