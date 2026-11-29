package org.ntust.app.tigerduck.browser

import com.google.re2j.Matcher
import com.google.re2j.Pattern
import com.google.re2j.PatternSyntaxException

/**
 * What find in page looks for, as an RE2 pattern ([Pattern]), which matches in time linear in the
 * text: no pattern can backtrack for minutes, as one can in a backtracking engine such as
 * Android's `java.util.regex` (ICU), which also reads the text whole and so cannot be stopped
 * half way. What RE2 has no linear way to match, a backreference or a lookaround, does not
 * compile, as a broken expression does not; nor does one [BrowserFindRegexShape] does not read.
 */
internal object BrowserFindPattern {
    /**
     * [query] read as [mode], ignoring case; null for a plain query of only white space, a query
     * longer than [BrowserFindRegexShape.MAX_LENGTH], or an expression that does not compile, would
     * compile too large or has a word boundary only a backtracking search could place
     * ([BrowserFindRegexShape.read]), which is never handed to RE2. A space in plain text matches
     * any run of white space, at its ends too, as a page's source line breaks show as a single space.
     */
    fun of(query: String, mode: FindMode): FindPattern? {
        val reading = read(query, mode) ?: return null
        return try {
            val pattern = Pattern.compile(reading.source, Pattern.CASE_INSENSITIVE)
            FindPattern(pattern, end = if (reading.ends) pattern.namedGroups()[BrowserFindRegexShape.END] ?: return null else 0, reading.leading)
        } catch (_: PatternSyntaxException) {
            null
        } catch (_: StackOverflowError) {
            // A pattern nested thousands deep: no answer is better than a crash.
            null
        }
    }

    /** What [of] compiles for [query], measured; null where it compiles nothing. */
    fun read(query: String, mode: FindMode): BrowserFindRegexShape.Reading? {
        if (mode == FindMode.PLAIN && query.isBlank()) return null
        if (query.length > BrowserFindRegexShape.MAX_LENGTH) return null
        return when (mode) {
            FindMode.PLAIN -> BrowserFindRegexShape.bounded(plain(query))
            FindMode.REGEX -> BrowserFindRegexShape.read(query, ::unicodeShorthands)
        }
    }

    /** [query] as itself, each run of white space in it a run of any. */
    private fun plain(query: String): String = buildString {
        var start = 0
        while (start < query.length) {
            val space = query[start].isWhitespace()
            var end = start
            while (end < query.length && query[end].isWhitespace() == space) end++
            append(if (space) "$SPACE+" else Pattern.quote(query.substring(start, end)))
            start = end
        }
    }

    /**
     * [pattern] with `\d`, `\w`, `\s` and their negations read as Unicode's, as ICU reads them on
     * the iPhone: RE2 reads them as ASCII, where `\w` is no Chinese character and `\d` no
     * full-width digit. A shorthand quoted (`\Q…\E`) or after an escaped backslash stays as it is;
     * in a class (`[…]`), `\W` and `\S` stay ASCII's, as a class cannot hold a negated one.
     */
    fun unicodeShorthands(pattern: String): String = buildString {
        var i = 0
        var inClass = false
        var quoted = false
        while (i < pattern.length) {
            val c = pattern[i]
            when {
                quoted -> {
                    if (pattern.startsWith("\\E", i)) quoted = false
                    val step = if (quoted) 1 else 2
                    append(pattern, i, i + step)
                    i += step
                }
                c == '\\' && i + 1 < pattern.length -> {
                    val next = pattern[i + 1]
                    if (next == 'Q') quoted = true
                    append((if (inClass) IN_CLASS else OUTSIDE)[next] ?: pattern.substring(i, i + 2))
                    i += 2
                }
                c == '[' && !inClass -> {
                    inClass = true
                    append(c)
                    i++
                    // A `]` first, after any `^`, is the class's own.
                    if (pattern.startsWith("^", i)) append(pattern[i++])
                    if (pattern.startsWith("]", i)) append(pattern[i++])
                }
                c == '[' && pattern.startsWith("[:", i) && pattern.indexOf(":]", i + 2) >= 0 -> {
                    val end = pattern.indexOf(":]", i + 2) + 2
                    append(pattern, i, end)
                    i = end
                }
                else -> {
                    if (c == ']') inClass = false
                    append(c)
                    i++
                }
            }
        }
    }

    /** Unicode's white space (`White_Space`): tab to carriage return, NEL and the separators. */
    private const val SPACE_CHARS = "\\t-\\r\\x{85}\\p{Z}"
    private const val SPACE = "[$SPACE_CHARS]"

    private const val WORD_CHARS = BrowserFindWords.WORD_CHARS

    private val OUTSIDE = mapOf(
        'd' to "\\p{Nd}",
        'D' to "\\P{Nd}",
        'w' to "[$WORD_CHARS]",
        'W' to "[^$WORD_CHARS]",
        's' to SPACE,
        'S' to "[^$SPACE_CHARS]",
    )

    private val IN_CLASS = mapOf(
        'd' to "\\p{Nd}",
        'D' to "\\P{Nd}",
        'w' to WORD_CHARS,
        's' to SPACE_CHARS,
    )
}

/**
 * A compiled find: the RE2 [pattern]; the group that marks where a match ends, before a character
 * a boundary at its end read ([end], 0 for none); and the word boundaries that hold at a match's
 * start, `\b` (true) or `\B` (false), which the pattern no longer says.
 */
internal class FindPattern(val pattern: Pattern, private val end: Int, private val leading: List<Boolean>) {
    /** Whether the boundaries the expression started with hold at [start] in [text]. */
    fun startsAt(text: CharSequence, start: Int): Boolean = leading.all { BrowserFindWords.isBoundary(text, start) == it }

    /** Where [matcher]'s match ends, the character a boundary at its end read left out. */
    fun endOf(matcher: Matcher): Int = if (end > 0) matcher.start(end) else matcher.end()
}
