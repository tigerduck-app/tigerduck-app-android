package org.ntust.app.tigerduck.ui.screen.files

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.core.content.FileProvider
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.util.fileProviderAuthority
import java.io.File
import java.util.UUID

/**
 * Lets [selector]'s text be selected on the page this is on: a long press takes a word, a drag from it
 * or from a handle goes on over as many lines as it reaches, the page moving along at its edges, and
 * the phone's own toolbar copies it or takes the whole file. A tap, or Back, lets it go. [sideways] is
 * the page's own scroll across, null while its lines wrap.
 */
internal fun Modifier.selectsText(selector: TextSelector, list: LazyListState, sideways: ScrollState?): Modifier = composed {
    val haptics = LocalHapticFeedback.current
    val toolbar = LocalTextToolbar.current
    val context = LocalContext.current
    val focus = remember { FocusRequester() }
    var page by remember { mutableStateOf(Rect.Zero) }
    val edge = with(LocalDensity.current) { EDGE.toPx() }
    val handle = with(LocalDensity.current) { HANDLE_RADIUS.toPx() * 2 }
    fun copy() {
        copyText(context, selector.text)
        selector.clear()
    }

    BackHandler(enabled = selector.range != null) { selector.clear() }
    LaunchedEffect(selector.finger != null) {
        while (selector.finger != null) {
            withFrameNanos {}
            val finger = selector.finger ?: break
            val down = pull(finger.y, page.height, edge).let { if (it == 0f) 0f else list.scrollBy(it) }
            val across = pull(finger.x, page.width, edge).let { if (it == 0f || sideways == null) 0f else sideways.scrollBy(it) }
            if (down != 0f || across != 0f) selector.drag(finger)
        }
    }
    // Where the toolbar stands, if it does: measured again as the text is laid out anew.
    val bounds by remember(selector, sideways) {
        derivedStateOf {
            val still = selector.finger == null && !list.isScrollInProgress && sideways?.isScrollInProgress != true
            if (still) selector.bounds(page.width, page.height, handle)?.translate(page.topLeft) else null
        }
    }
    LaunchedEffect(bounds, selector.range) {
        val at = bounds ?: return@LaunchedEffect toolbar.hide()
        focus.requestFocus()
        toolbar.showMenu(at, onCopyRequested = ::copy, onSelectAllRequested = if (selector.isAll) null else selector::selectAll)
    }
    DisposableEffect(toolbar) { onDispose { toolbar.hide() } }

    onGloballyPositioned { page = Rect(it.positionInRoot(), it.size.toSize()) }
        .focusRequester(focus)
        .onKeyEvent {
            when {
                it.type != KeyEventType.KeyDown || !it.isCtrlPressed -> false
                it.key == Key.C && selector.range != null -> true.also { copy() }
                it.key == Key.A -> true.also { selector.selectAll() }
                else -> false
            }
        }
        .focusable()
        .pointerInput(selector) {
            awaitEachGesture {
                // Before the list sees it, as a handle is dragged rather than the page.
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (selector.grab(down.position, HANDLE_RADIUS.toPx(), HANDLE_TOUCH.toPx())) {
                    down.consume()
                    dragEnd(down.id, selector)
                    return@awaitEachGesture
                }
                val pressed = awaitLongPressOrCancellation(down.id)
                if (pressed == null) {
                    // A tap: a drag was the list's, which took it.
                    if (currentEvent.changes.all { it.changedToUpIgnoreConsumed() && !it.isConsumed }) selector.clear()
                } else if (selector.press(pressed.position)) {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    dragEnd(pressed.id, selector)
                }
            }
        }
}

/** Follows the finger [id] until it lifts, taking every move before the list does. */
private suspend fun AwaitPointerEventScope.dragEnd(id: PointerId, selector: TextSelector) {
    try {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            event.changes.forEach { it.consume() }
            val change = event.changes.firstOrNull { it.id == id } ?: break
            if (!change.pressed) break
            if (change.position != change.previousPosition) selector.drag(change.position)
        }
    } finally {
        selector.release()
    }
}

/** How far the page moves in a frame for a finger at [at] of [size]: none but near an edge, faster the nearer. */
private fun pull(at: Float, size: Float, edge: Float): Float = when {
    at < edge -> at - edge
    at > size - edge -> at - (size - edge)
    else -> 0f
}.coerceIn(-edge, edge) / 3

/** The two handles of [selector]'s text, over the page. They are drawn only: [selectsText] has their touches. */
@Composable
internal fun SelectionHandles(selector: TextSelector) {
    val color = LocalTextSelectionColors.current.handleColor
    Canvas(Modifier.fillMaxSize()) {
        val range = selector.range ?: return@Canvas
        selector.handleAt(range.min, isStart = true)?.let { handle(it, color, isStart = true) }
        selector.handleAt(range.max, isStart = false)?.let { handle(it, color, isStart = false) }
    }
}

/** A drop as Android's own: a disc with a square corner at [tip], to the left of the start and to the right of the end. */
private fun DrawScope.handle(tip: Offset, color: Color, isStart: Boolean) {
    val radius = HANDLE_RADIUS.toPx()
    val side = if (isStart) -radius else radius
    drawCircle(color, radius, tip + Offset(side, radius))
    drawRect(color, Offset(if (isStart) tip.x - radius else tip.x, tip.y), Size(radius, radius))
}

/**
 * What a screen reader offers on a row, as its long press and drags are out of reach there: copying
 * what is selected, or the whole file with nothing selected, and selecting all.
 */
internal fun Modifier.copiedByScreenReader(selector: TextSelector): Modifier = composed {
    val context = LocalContext.current
    val copy = context.getString(android.R.string.copy)
    val selectAll = context.getString(android.R.string.selectAll)
    semantics {
        customActions = listOfNotNull(
            CustomAccessibilityAction(copy) {
                copyText(context, selector.text.ifEmpty { selector.rows.text })
                selector.clear()
                true
            },
            if (selector.isAll) null else CustomAccessibilityAction(selectAll) { selector.selectAll(); true },
        )
    }
}

/** Draws [selected] of a row behind its text; the line break of a selected line as a letter's room after it. */
internal fun Modifier.selectionBehind(layout: () -> TextLayoutResult?, color: Color, letter: Float, selected: () -> TextRange?): Modifier =
    drawBehind {
        val range = selected() ?: return@drawBehind
        val text = layout() ?: return@drawBehind
        val length = text.layoutInput.text.length
        if (range.min < minOf(range.max, length)) drawPath(text.getPathForRange(range.min, minOf(range.max, length)), color)
        if (range.max > length) {
            val line = text.lineCount - 1
            val top = text.getLineTop(line)
            val end = text.lineEnd(line)
            val left = if (end == text.getLineRight(line)) end else end - letter / 2
            drawRect(color, Offset(left, top), Size(letter / 2, text.getLineBottom(line) - top))
        }
    }

/** Copies [text]; what is past the most an app may hand over goes as a file, which a paste reads the text of. */
private fun copyText(context: Context, text: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    if (clipboard == null || text.isEmpty()) return
    try {
        clipboard.setPrimaryClip(ClipData.newPlainText("text", text))
    } catch (_: RuntimeException) {
        val copied = runCatching {
            val folder = File(context.cacheDir, "copied_text").apply { mkdirs() }
            // A name of its own each time: a paste may still be reading the last, which is kept until the next.
            folder.listFiles().orEmpty().sortedByDescending { it.lastModified() }.drop(1).forEach { it.delete() }
            val file = File(folder, "${UUID.randomUUID()}.txt")
            file.writeText(text)
            clipboard.setPrimaryClip(ClipData("text", arrayOf("text/plain"), ClipData.Item(FileProvider.getUriForFile(context, fileProviderAuthority(context), file))))
        }
        if (copied.isFailure) return
    }
    // Android 13 and later say so themselves.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) Toast.makeText(context, R.string.browser_copied, Toast.LENGTH_SHORT).show()
}

private val EDGE = 48.dp
private val HANDLE_RADIUS = 10.dp
private val HANDLE_TOUCH = 24.dp
