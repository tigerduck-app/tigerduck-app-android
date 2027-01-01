package org.ntust.app.tigerduck.ui.screen.announcements

import org.ntust.app.tigerduck.network.model.BulletinDetail
import org.ntust.app.tigerduck.util.MarkdownEmphasis

/**
 * What the bulletin detail renders as its body. Ports the iPhone's `BulletinBodyRenderer.swift`
 * so both apps pick the same field and make the same fix-ups to the server's markdown.
 */
internal object BulletinBodyRenderer {

    /**
     * The first non-blank of `body_clean` (the LLM's cleaned markdown, every fact kept), `body_md`
     * (the raw scrape), the detail's summary, and [fallbackSummary] (the list row's); trimmed, or
     * empty when there is none.
     */
    fun bodyMarkdown(detail: BulletinDetail, fallbackSummary: String? = null): String =
        sequenceOf(detail.bodyClean, detail.bodyMd, detail.summary, fallbackSummary)
            .mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }
            .firstOrNull()
            .orEmpty()

    /**
     * Rewrites the shapes the CommonMark parser leaves as raw text. The LLM writes `*   ` and `+ `
     * list markers, and the school puts `**` flush against full-width punctuation, where the
     * closing run fails the flanking rules and both `**` show. A space between the run and the
     * punctuation is what lets the bold through.
     *
     * The list-marker pattern stays within a line (`[ \t]`, where the iPhone's has `\s`), so a
     * bare `*` cannot pull the line below it up into a list item.
     */
    fun normalize(source: String): String {
        // The open fence's character and length: only a run of the same character, at least as
        // long, closes it.
        var fence: String? = null
        return source.split('\n').joinToString("\n") { line ->
            val run = FENCE.find(line)?.groupValues?.get(1)
            val open = fence
            when {
                open != null -> line.also {
                    if (run != null && run[0] == open[0] && run.length >= open.length && line.trim() == run) fence = null
                }
                run != null -> line.also { fence = run }
                // A `* * *` line is a thematic break, not a list.
                THEMATIC_BREAK.matches(line) -> line
                else -> outsideLiterals(line.replace(LIST_MARKER, "$1- "))
            }
        }
    }

    // The bold fix-ups, on the parts of [line] outside inline code, link destinations and URLs,
    // where a space added inside would change the code or break the link.
    private fun outsideLiterals(line: String): String {
        val out = StringBuilder()
        var at = 0
        for (literal in LITERAL.findAll(line)) {
            out.append(bold(line, at, literal.range.first)).append(literal.value)
            at = literal.range.last + 1
        }
        return out.append(bold(line, at, line.length)).toString()
    }

    // [line] from [start] to [end], its bold spaced wherever the iPhone spaces it, and wherever
    // else the mark needs it to show, by what stands beside it in the whole line: a link may.
    private fun bold(line: String, start: Int, end: Int): String = BOLD.replace(line.substring(start, end)) { match ->
        val inner = match.groupValues[1]
        val before = line.getOrNull(start + match.range.first - 1)
        val after = line.getOrNull(start + match.range.last + 1)
        val spaceBefore = before != null && before in OPENING_BRACKETS || MarkdownEmphasis.needsSpace(inner.first(), before)
        val spaceAfter = after != null && !after.isWhitespace() && (after in STOPS || after in CLOSING_BRACKETS || inner.last() in STOPS) ||
            MarkdownEmphasis.needsSpace(inner.last(), after)
        (if (spaceBefore) " " else "") + match.value + (if (spaceAfter) " " else "")
    }

    private val LIST_MARKER = Regex("""^([ \t]*)[*+][ \t]+""")
    private val FENCE = Regex("""^[ \t]{0,3}(`{3,}|~{3,})""")
    private val THEMATIC_BREAK = Regex("""[ \t]{0,3}([*_-])([ \t]*\1){2,}[ \t]*""")
    private val LITERAL = Regex(
        """(`+)[\s\S]*?(?<!`)\1(?!`)|\]\((?:[^()\\]|\\.|\([^()]*\))*\)|<https?://[^>]*>|https?://[^\s、。，．：；！？「」『』（）]+""",
    )
    // Spaces just inside mean the two marks are not a pair: one closes, the other opens the next.
    private val BOLD = Regex("""\*\*(?!\s)([^*\n]+)(?<!\s)\*\*""")
    private const val STOPS = "、。，．：；！？"
    private const val OPENING_BRACKETS = "「『（"
    private const val CLOSING_BRACKETS = "」』）"
}
