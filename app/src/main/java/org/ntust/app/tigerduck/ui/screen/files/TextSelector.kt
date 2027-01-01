package org.ntust.app.tigerduck.ui.screen.files

import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.ResolvedTextDirection
import org.ntust.app.tigerduck.files.TextRows
import kotlin.math.abs

/**
 * What is selected of a text file, as places in the file's own text, so it goes on over any number of
 * lines, stays while its rows scroll away, and copies as the file has it, with every line break
 * (tigerduck-app#1351). A `SelectionContainer` over a lazy list only knows the rows on screen, and
 * joins them into one line.
 *
 * [list] shows [rows], after [rowsFrom] other items.
 */
internal class TextSelector(val rows: TextRows, private val list: LazyListState, private val rowsFrom: Int) {
    /** What is selected, from where it was begun to where it was dragged; null for nothing. */
    var range by mutableStateOf<TextRange?>(null)
        private set

    /** Where the finger that drags an end is, in the page; null while none does. */
    var finger by mutableStateOf<Offset?>(null)
        private set

    /** Where the rows' text starts from the page's left edge, scrolled sideways or not. */
    var textLeft: () -> Float = { 0f }

    /** The rows on screen, as they were last laid out. */
    private val layouts = mutableStateMapOf<Int, TextLayoutResult>()

    /** What the dragged end is measured from: a word as it was pressed, or the other end alone. */
    private var held = TextRange.Zero

    /** From the finger to the place it drags, as a handle hangs under its line. */
    private var reach = Offset.Zero

    val text: String get() = range?.let { rows.text.substring(it.min, it.max) }.orEmpty()
    val isAll: Boolean get() = range?.let { it.min == 0 && it.max == rows.text.length } == true

    fun laidOut(row: Int, layout: TextLayoutResult?) {
        if (layout == null) layouts.remove(row) else layouts[row] = layout
    }

    fun clear() {
        finger = null
        range = null
    }

    fun selectAll() {
        if (rows.text.isNotEmpty()) range = TextRange(0, rows.text.length)
    }

    /** What of [row] is selected, as places in the row; its line break is the place after its last. */
    fun inRow(row: Int): TextRange? {
        val range = range ?: return null
        val start = rows.start(row)
        val from = maxOf(range.min, start)
        val to = minOf(range.max, rows.end(row) + if (endsLine(row)) 1 else 0)
        return if (from < to) TextRange(from - start, to - start) else null
    }

    /** Whether the file has a line break after [row], rather than the rest of a long line or nothing. */
    private fun endsLine(row: Int) = rows.end(row) < rows.text.length && rows.text[rows.end(row)] == '\n'

    /** A long press at [point]: the word there is selected, and the finger goes on to drag from it. */
    fun press(point: Offset): Boolean {
        val word = wordAt(point) ?: return false
        held = word
        reach = Offset.Zero
        range = word
        finger = point
        return true
    }

    /**
     * Whether [point] is on one of the handles, which the finger then drags: no farther than [touch]
     * from its disc of [radius], and under the text, so the word over it can still be tapped.
     */
    fun grab(point: Offset, radius: Float, touch: Float): Boolean {
        val range = range ?: return false
        val (place, other, tip) = listOfNotNull(
            handleAt(range.max, isStart = false)?.let { Triple(range.max, range.min, it) },
            handleAt(range.min, isStart = true)?.let { Triple(range.min, range.max, it) },
        ).filter { (place, _, tip) ->
            val disc = tip + Offset(if (place == range.min) -radius else radius, radius)
            point.y >= tip.y && (disc - point).getDistance() <= touch
        }.minByOrNull { (place, _, tip) -> abs(tip.x + (if (place == range.min) -radius else radius) - point.x) } ?: return false
        held = TextRange(other)
        reach = tip - point - Offset(0f, 1f)
        finger = point
        return true
    }

    /** The finger is at [point], or the page moved under it. */
    fun drag(point: Offset) {
        // Copied, or let go by the keyboard, under the finger.
        if (range == null) return
        finger = point
        val at = point + reach
        val (row, inRow) = placeAt(at) ?: return
        // Past the last row, its line break too, which no row follows.
        val place = if (isPastEnd(at)) rows.text.length else rows.start(row) + inRow
        range = when {
            place < held.min -> TextRange(held.max, place)
            place > held.max -> TextRange(held.min, place)
            // A handle dragged onto the other end leaves the one character last between them.
            held.collapsed -> return
            else -> held
        }
    }

    fun release() {
        finger = null
    }

    /** Under the line [place] is in, at its left or right, in the page; null while its row is off it. */
    fun handleAt(place: Int, isStart: Boolean): Offset? {
        val item = visibleRows().firstOrNull { holds(it.index - rowsFrom, place, isStart) } ?: return null
        val row = item.index - rowsFrom
        val layout = layouts[row] ?: return null
        val at = (place - rows.start(row)).coerceIn(0, layout.layoutInput.text.length)
        // The end of a wrapped line is drawn where it ends, not at the start of the next.
        val line = layout.getLineForOffset(if (isStart || at == 0) at else at - 1)
        val x = if (isStart || at == 0) layout.getHorizontalPosition(at, true) else endOf(layout, at)
        return Offset(textLeft() + x, top(item) + layout.getLineBottom(line))
    }

    private fun endOf(layout: TextLayoutResult, at: Int): Float {
        val line = layout.getLineForOffset(at - 1)
        return if (layout.getLineForOffset(at) == line) layout.getHorizontalPosition(at, true) else layout.lineEnd(line)
    }

    private fun holds(row: Int, place: Int, isStart: Boolean): Boolean {
        val end = rows.end(row) + if (endsLine(row)) 1 else 0
        return if (isStart) place >= rows.start(row) && (place < end || row == rows.size - 1) else place > rows.start(row) && place <= end
    }

    /** What of the selection is on a page of [height], with a [handle] under its end, for the toolbar to stand clear of; null while it is all off it. */
    fun bounds(width: Float, height: Float, handle: Float): Rect? {
        val shown = visibleRows().filter { inRow(it.index - rowsFrom) != null }
        if (shown.isEmpty()) return null
        val top = range?.let { handleAt(it.min, isStart = true) }
        val bottom = range?.let { handleAt(it.max, isStart = false) }
        val firstLine = top?.let { layouts[shown.first().index - rowsFrom]?.getLineBottom(0) ?: 0f } ?: 0f
        return Rect(0f, (top?.y?.minus(firstLine) ?: 0f).coerceIn(0f, height), width, (bottom?.y?.plus(handle) ?: height).coerceIn(0f, height))
    }

    private fun visibleRows(): List<LazyListItemInfo> = list.layoutInfo.visibleItemsInfo.filter { it.index >= rowsFrom }

    private fun top(item: LazyListItemInfo): Float = (item.offset - list.layoutInfo.viewportStartOffset).toFloat()

    private fun isPastEnd(point: Offset): Boolean =
        list.layoutInfo.visibleItemsInfo.lastOrNull()?.let { it.index - rowsFrom == rows.size - 1 && point.y > top(it) + it.size } == true

    /** The row nearest [point] and the place in it: past the rows, in the first or the last one on the page. */
    private fun placeAt(point: Offset): Pair<Int, Int>? {
        val shown = visibleRows()
        val item = shown.lastOrNull { top(it) <= point.y } ?: shown.firstOrNull() ?: return null
        val row = item.index - rowsFrom
        val layout = layouts[row] ?: return null
        val inRow = layout.getOffsetForPosition(Offset(point.x - textLeft(), point.y - top(item)))
        return row to inRow.coerceAtMost(rows.end(row) - rows.start(row))
    }

    /** The word at [point], or on an empty line its line break; null over the note above the rows. */
    private fun wordAt(point: Offset): TextRange? {
        if (visibleRows().firstOrNull()?.let { it.index > 0 && it.index == rowsFrom && point.y < top(it) } == true) return null
        val (row, inRow) = placeAt(point) ?: return null
        val layout = layouts[row] ?: return null
        val start = rows.start(row)
        val word = layout.getWordBoundary(inRow)
        if (!word.collapsed) return TextRange(start + word.min, start + word.max)
        // No word, as in an empty line or at a symbol outside every script: the one character there, whole.
        val place = start + inRow
        return when {
            place < rows.text.length -> TextRange(place, rows.text.offsetByCodePoints(place, 1))
            place > 0 -> TextRange(rows.text.offsetByCodePoints(place, -1), place)
            else -> null
        }
    }
}

/** Where [line] ends: at its left where its text runs to the left. */
internal fun TextLayoutResult.lineEnd(line: Int): Float =
    if (getParagraphDirection(getLineStart(line)) == ResolvedTextDirection.Rtl) getLineLeft(line) else getLineRight(line)
