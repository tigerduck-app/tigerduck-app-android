package org.ntust.app.tigerduck.files

/**
 * A text's lines as the viewer draws them, one row each, a line longer than [MAX_ROW], or with more
 * tabs than [MAX_TABS], in several.
 * Kept as places in [text] rather than a string a row, as a megabyte of line breaks is a million rows.
 */
class TextRows private constructor(
    val text: String,
    private val starts: IntArray,
    private val ends: IntArray,
    /** Each row's line, counted from one; 0 on a row that goes on with the line above. */
    private val lines: IntArray,
    /**
     * The rows likeliest to take the most room on one line, for a screen to measure: how wide a
     * Chinese character or a box is drawn beside a letter is the font's to say. By their length, by
     * their wide characters, and by the two together.
     */
    val widest: List<Int>,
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
        private val widest = IntArray(3)
        private val most = intArrayOf(-1, -1, -1)

        /** The line from [start] to [end], in rows that never end between a character's two halves. */
        fun addLine(start: Int, end: Int, number: Int) {
            var from = start
            do {
                var to = afterTabs(from, minOf(from + MAX_ROW, end))
                if (to < end && text[to - 1].isHighSurrogate()) to--
                addRow(from, to, if (from == start) number else 0)
                from = to
            } while (from < end)
        }

        /** Past the last tab a row from [start] may hold, or [end]. */
        private fun afterTabs(start: Int, end: Int): Int {
            var tabs = 0
            for (i in start until end) if (text[i] == '\t' && ++tabs == MAX_TABS) return i + 1
            return end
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
            var narrow = 0
            var wide = 0
            var thirds = 0
            for (i in start until end) {
                val c = text[i]
                if (c == '\t') narrow += TAB_COLUMNS else if (isWide(c)) wide++ else narrow++
                thirds += if (c == '\t') TAB_THIRDS else thirdsOf(c)
            }
            keepWidest(0, narrow + wide)
            keepWidest(1, wide)
            keepWidest(2, thirds)
            size++
        }

        private fun keepWidest(measure: Int, amount: Int) {
            if (amount <= most[measure]) return
            most[measure] = amount
            widest[measure] = size
        }

        fun build() = TextRows(text, starts.copyOf(size), ends.copyOf(size), lines.copyOf(size), widest.distinct())
    }

    companion object {
        /** The longest row, in characters, so a minified file's one line can still be drawn. */
        const val MAX_ROW = 2_000

        /** The most tabs in a row: each is drawn with a layout of its own. */
        const val MAX_TABS = 200

        /** How many letters apart a tab's stops are. */
        const val TAB_COLUMNS = 4

        /** [TAB_COLUMNS] in the measure [thirdsOf] counts in. */
        const val TAB_THIRDS = TAB_COLUMNS * 3

        /**
         * How wide [c] is drawn, in thirds of a letter: in Android's fixed-width face a letter is
         * three fifths of the font's size, and a Chinese character, which another face draws, all of it.
         */
        fun thirdsOf(c: Char): Int = if (isWide(c)) 5 else if (c.isLowSurrogate()) 0 else 3

        /** Whether [c] is as wide as it is tall: Chinese, Japanese and Korean, their punctuation, an emoji's first half. */
        private fun isWide(c: Char): Boolean = when (c.code) {
            in 0x1100..0x115F, in 0x2E80..0xA4CF, in 0xAC00..0xD7A3, in 0xF900..0xFAFF, in 0xFE30..0xFE6F, in 0xFF01..0xFF60, in 0xFFE0..0xFFE6 -> true
            else -> c.isHighSurrogate()
        }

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
