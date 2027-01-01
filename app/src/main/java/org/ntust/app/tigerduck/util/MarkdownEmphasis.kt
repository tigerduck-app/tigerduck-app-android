package org.ntust.app.tigerduck.util

import org.intellij.markdown.html.isPunctuation
import org.intellij.markdown.html.isWhitespace

/**
 * Bold and italics the Markdown renderer's parser finds. By CommonMark's flanking rules a `**` with
 * punctuation inside it and a letter or digit outside neither opens nor closes, which Chinese, with
 * no spaces between its words, writes all the time: `**注意：**請`. A space outside lets it through.
 */
internal object MarkdownEmphasis {

    /**
     * Whether a mark between [inner], the character inside it, and [outer], the one outside (null at
     * the text's edge), needs a space outside to be read as one.
     */
    fun needsSpace(inner: Char, outer: Char?): Boolean =
        outer != null && isPunctuation(inner) && !isPunctuation(outer) && !isWhitespace(outer)

    private const val ASTERISK = "\\*"

    /** Bold or italics, by the characters that hold its place, never ones of a text, till [written] writes it. */
    enum class Mark(val marker: String, val open: Char, val close: Char) {
        BOLD("**", '﷐', '﷑'),
        ITALICS("*", '﷒', '﷓'),
    }

    /**
     * [content] within [mark], with all white space at its edges outside, and no mark around white
     * space alone. A typed asterisk at its end goes outside too: the renderer's parser takes none
     * of the marks after one for a close.
     */
    fun marked(content: String, mark: Mark): String {
        val start = content.indexOfFirst { !isWhitespace(it) }
        if (start < 0) return content
        var text = content.substring(start).trimEnd(::isWhitespace)
        while (text.endsWith(ASTERISK)) text = text.removeSuffix(ASTERISK).trimEnd(::isWhitespace)
        if (text.isEmpty()) return content
        return content.take(start) + mark.open + text + mark.close + content.drop(start + text.length)
    }

    /**
     * [text] with what [marked] left in it written as Markdown: a space where a run of marks
     * [needsSpace] or where one mark ends and another begins, whose asterisks would run together.
     */
    fun written(text: String): String {
        if (text.none(::isHeld)) return text
        val marks = withoutRepeats(text)
        return buildString {
            var at = 0
            while (at < marks.length) {
                if (!isHeld(marks[at])) {
                    append(marks[at++])
                    continue
                }
                val opens = opens(marks[at])
                val end = (at until marks.length).firstOrNull { !isHeld(marks[it]) || opens(marks[it]) != opens } ?: marks.length
                val before = marks.getOrNull(at - 1)
                val after = marks.getOrNull(end)
                if (opens && before != null && !isHeld(before) && after != null && needsSpace(after, before)) append(' ')
                for (i in at until end) append(markOf(marks[i]).marker)
                if (!opens && before != null && after != null && (isHeld(after) || needsSpace(before, after))) append(' ')
                at = end
            }
        }
    }

    /** [text] without a mark inside its own kind, and with two of a kind that meet (`**a****b**`) as one. */
    private fun withoutRepeats(text: String): String {
        val result = StringBuilder()
        val depth = IntArray(Mark.entries.size)
        for (c in text) {
            if (!isHeld(c)) {
                result.append(c)
                continue
            }
            val mark = markOf(c)
            if (opens(c)) {
                if (depth[mark.ordinal]++ > 0) continue
                if (result.lastOrNull() == mark.close) result.setLength(result.length - 1) else result.append(c)
            } else if (depth[mark.ordinal] > 0 && --depth[mark.ordinal] == 0) {
                result.append(c)
            }
        }
        return result.toString()
    }

    private fun isHeld(c: Char) = c in Mark.BOLD.open..Mark.ITALICS.close
    private fun opens(c: Char) = Mark.entries.any { it.open == c }
    private fun markOf(c: Char) = Mark.entries.first { it.open == c || it.close == c }
}
