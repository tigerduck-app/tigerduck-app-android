package org.ntust.app.tigerduck.files

/**
 * A text's lines as the viewer draws them, one row each, a line longer than [MAX_ROW] in several.
 * Kept as places in [text] rather than a string a row, as a megabyte of line breaks is a million rows.
 */
class TextRows private constructor(
    val text: String,
    private val starts: IntArray,
    private val ends: IntArray,
    /** Each row's line, counted from one; 0 on a row that goes on with the line above. */
    private val lines: IntArray,
    /** The row that takes the most room on one line. */
    val widest: Int,
) {
    val size: Int get() = starts.size

    fun start(row: Int): Int = starts[row]
    fun end(row: Int): Int = ends[row]
    fun text(row: Int): String = text.substring(starts[row], ends[row])

    /** The row's line number, or null on one that goes on with the line above. */
    fun lineNumber(row: Int): Int? = lines[row].takeIf { it > 0 }

    private class Builder(private val text: String) {
        private var starts = IntArray(1_024)
        private var ends = IntArray(1_024)
        private var lines = IntArray(1_024)
        private var size = 0
        private var widest = 0
        private var widestCells = -1

        /** The line from [start] to [end], in rows that never end between a character's two halves. */
        fun addLine(start: Int, end: Int, number: Int) {
            var from = start
            do {
                var to = minOf(from + MAX_ROW, end)
                if (to < end && text[to - 1].isHighSurrogate()) to--
                addRow(from, to, if (from == start) number else 0)
                from = to
            } while (from < end)
        }

        private fun addRow(start: Int, end: Int, line: Int) {
            if (size == starts.size) {
                starts = starts.copyOf(size * 2)
                ends = ends.copyOf(size * 2)
                lines = lines.copyOf(size * 2)
            }
            starts[size] = start
            ends[size] = end
            lines[size] = line
            var cells = 0
            for (i in start until end) cells += cells(text[i])
            if (cells > widestCells) {
                widestCells = cells
                widest = size
            }
            size++
        }

        /** Roughly how wide [c] is drawn, in Latin letters: a Chinese character takes two, a tab a few. */
        private fun cells(c: Char): Int = if (c == '\t') 4 else if (c >= 'ᄀ') 2 else 1

        fun build() = TextRows(text, starts.copyOf(size), ends.copyOf(size), lines.copyOf(size), widest)
    }

    companion object {
        /** The longest row, in characters, so a minified file's one line can still be drawn. */
        const val MAX_ROW = 2_000

        /** [text]'s rows, at least one. A line break at the very end starts no line of its own. */
        fun of(text: String): TextRows {
            val end = if (text.endsWith('\n')) text.length - 1 else text.length
            val rows = Builder(text)
            var start = 0
            var number = 1
            while (true) {
                val stop = text.indexOf('\n', start).let { if (it < 0 || it > end) end else it }
                rows.addLine(start, stop, number++)
                if (stop >= end) return rows.build()
                start = stop + 1
            }
        }
    }
}
