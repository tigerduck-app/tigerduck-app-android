package org.ntust.app.tigerduck.browser

import com.google.re2j.FindRegexp

/**
 * Word characters as find reads them: letters, marks, decimal digits and connector punctuation, as
 * the iPhone's ICU reads `\w`, so a Chinese character and a full-width digit are word characters and
 * `_` is one. Taken from RE2/J's own tables ([FindRegexp.wordRanges]), the very ones its `\w` class
 * as find writes it is built from, so what a class matches and what kind it is never disagree. Also
 * the kind of character a part of an expression matches, for [BrowserFindRegexShape]: only [WORD]s,
 * only [OTHER]s, or [EITHER].
 */
internal object BrowserFindWords {
    const val WORD = 1
    const val OTHER = 2
    const val EITHER = 3

    /** The word characters, as an RE2 class's contents. */
    const val WORD_CHARS = "\\p{L}\\p{M}\\p{Nd}\\p{Pc}"

    private val words get() = FindRegexp.wordRanges

    /** The first word range ending at or after [codePoint], by its low end's index in [words]; past the end when none does. */
    private fun rangeFrom(codePoint: Int): Int {
        var low = 0
        var high = words.size / 2
        while (low < high) {
            val middle = (low + high) ushr 1
            if (words[2 * middle + 1] < codePoint) low = middle + 1 else high = middle
        }
        return 2 * low
    }

    fun isWord(codePoint: Int): Boolean = rangeFrom(codePoint).let { it < words.size && words[it] <= codePoint }

    fun maskOf(codePoint: Int): Int = if (isWord(codePoint)) WORD else OTHER

    /** The kinds a class of RE2/J's matches, from its [ranges], low and high in pairs; 0 for one that matches nothing. */
    fun rangesMask(ranges: IntArray): Int {
        var mask = 0
        for (pair in 0 until ranges.size / 2) {
            val low = ranges[2 * pair]
            val high = ranges[2 * pair + 1]
            val at = rangeFrom(low)
            // Some word character in it, and all of it one word range.
            if (at < words.size && words[at] <= high) mask = mask or WORD
            if (at >= words.size || words[at] > low || words[at + 1] < high) mask = mask or OTHER
            if (mask == EITHER) break
        }
        return mask
    }

    /** Whether [text] has a word boundary at [index]: a word character on one side of it and not the other. */
    fun isBoundary(text: CharSequence, index: Int): Boolean {
        val before = index > 0 && isWord(Character.codePointBefore(text, index))
        val after = index < text.length && isWord(Character.codePointAt(text, index))
        return before != after
    }
}
