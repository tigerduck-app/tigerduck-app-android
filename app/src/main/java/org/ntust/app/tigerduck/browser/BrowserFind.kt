package org.ntust.app.tigerduck.browser

/** How find in page reads what is typed: as it is, or as a regular expression. */
enum class FindMode { PLAIN, REGEX }

/**
 * Find in page, as the iPhone's: the page script ([BrowserFindScript]) collects the page's text in
 * runs and highlights the matches; matching ([ranges]) runs in the app, off the main thread, in
 * linear time and within a budget. Run in the page, it would hold the page's thread until done.
 * The WebView's own find (`findAllAsync`) has no regular expressions.
 */
object BrowserFind {
    /** Safari stops at a thousand matches too; more would only slow the page. */
    const val LIMIT = 1000

    /** How long a whole search may take: a pattern that runs out of time finds nothing. */
    const val BUDGET_MS = 500L

    /**
     * Each match of [query] in [texts] as `[text, start, end]`, in the UTF-16 offsets the DOM
     * counts, ignoring case, up to [LIMIT]; empty matches are skipped. None where
     * [BrowserFindPattern] has no pattern, and none once the search has run past [budgetMs], which
     * starts before the expression is read and compiled ([compile]), so that is part of it. The
     * matcher (RE2/J's, linear in the text) reads the text through [DeadlineChars], which stops a
     * long search on its next read past the deadline.
     */
    internal fun ranges(
        query: String,
        mode: FindMode,
        texts: List<String>,
        budgetMs: Long = BUDGET_MS,
        nanoTime: () -> Long = System::nanoTime,
        compile: (String, FindMode) -> FindPattern? = BrowserFindPattern::of,
    ): List<List<Int>> {
        val deadline = nanoTime() + budgetMs * 1_000_000
        val find = compile(query, mode) ?: return emptyList()
        if (nanoTime() > deadline) return emptyList()
        val found = mutableListOf<List<Int>>()
        try {
            for ((index, text) in texts.withIndex()) {
                if (found.size >= LIMIT) break
                if (nanoTime() > deadline) return emptyList()
                val chars = DeadlineChars(text, deadline, nanoTime)
                val matcher = find.pattern.matcher(chars)
                var from = 0
                while (found.size < LIMIT && from <= chars.length && matcher.find(from)) {
                    val start = matcher.start()
                    val end = find.endOf(matcher)
                    // A boundary the expression starts with fails here: the next match starts after.
                    if (!find.startsAt(chars, start)) {
                        from = past(chars, matcher.start())
                        continue
                    }
                    if (end > start) found += listOf(index, start, end)
                    // On from the match itself, not the character after it a boundary at its end read.
                    from = if (end > start) end else past(chars, matcher.start())
                }
            }
        } catch (_: DeadlinePassed) {
            return emptyList()
        } catch (_: StackOverflowError) {
            // A deeply nested pattern on a long run: no answer is better than a crash.
            return emptyList()
        }
        return found
    }

    /** The position after the whole character at [index], never inside a surrogate pair. */
    private fun past(chars: CharSequence, index: Int): Int =
        if (index < chars.length) index + Character.charCount(Character.codePointAt(chars, index)) else index + 1

    private object DeadlinePassed : RuntimeException() {
        private fun readResolve(): Any = DeadlinePassed
        override fun fillInStackTrace(): Throwable = this
    }

    /**
     * [chars] as the matcher reads them, which throws once [deadline] has passed: the matcher
     * reads every character it tries through [get], so a slow match stops on its next read.
     * The clock is read every so many reads, as reading it each time would slow every search.
     */
    private class DeadlineChars(
        private val chars: CharSequence,
        private val deadline: Long,
        private val nanoTime: () -> Long,
    ) : CharSequence {
        private var reads = 0

        override val length: Int get() = chars.length

        override fun get(index: Int): Char {
            if ((++reads and 0xFF) == 0 && nanoTime() > deadline) throw DeadlinePassed
            return chars[index]
        }

        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
            DeadlineChars(chars.subSequence(startIndex, endIndex), deadline, nanoTime)

        override fun toString(): String = chars.toString()
    }

    /**
     * Collects the page's text: its runs' texts, a JSON array of strings, in the order [mark] names
     * them; null (`null` in JSON) once the walk has taken longer than [budgetMs].
     */
    fun texts(budgetMs: Long = BUDGET_MS): String = call("texts", budgetMs = budgetMs)

    /**
     * Highlights [ranges], each `[run, start, end]`, in the colors of a page the WebView [dark]ens
     * or of one it draws as it is; gives how many matches it highlighted.
     */
    fun mark(ranges: List<List<Int>>, dark: Boolean = false): String =
        call("mark", ranges.joinToString(",", "[", "]") { it.joinToString(",", "[", "]") }, dark = dark)

    /** Makes match [index] the current one: it is scrolled to the middle, and the rest of the page dimmed. */
    fun select(index: Int): String = call("select", index = index)

    /** Takes the highlights and the dimming away, leaving the page's text nodes as they were. */
    fun clear(): String = call("clear")

    private fun call(action: String, ranges: String = "[]", index: Int = 0, budgetMs: Long = BUDGET_MS, dark: Boolean = false): String =
        "(function(action, ranges, index, budget, dark) {\n${BrowserFindScript.SOURCE}\n})('$action', $ranges, $index, $budgetMs, $dark);"
}
