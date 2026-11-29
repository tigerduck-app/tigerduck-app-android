package org.ntust.app.tigerduck.browser

import com.google.re2j.Pattern
import com.google.re2j.PatternSyntaxException

/**
 * What find in page looks for, as an RE2 pattern ([Pattern]), which matches in time linear in the
 * text: no pattern can backtrack for minutes, as one can in a backtracking engine such as
 * Android's `java.util.regex` (ICU), which also reads the text whole and so cannot be stopped
 * half way. What RE2 has no linear way to match, a backreference or a lookaround, does not
 * compile, as a broken expression does not.
 */
internal object BrowserFindPattern {
    /**
     * [query] read as [mode], ignoring case; null for a plain query of only white space, a query
     * longer than [BrowserFindRegexShape.MAX_LENGTH], or an expression that does not compile or
     * would compile too large ([BrowserFindRegexShape.fits]), which is never handed to RE2. A space
     * in plain text matches any run of white space, at its ends too, as a page's source line breaks
     * show as a single space.
     */
    fun of(query: String, mode: FindMode): Pattern? {
        if (mode == FindMode.PLAIN && query.isBlank()) return null
        if (query.length > BrowserFindRegexShape.MAX_LENGTH) return null
        val source = when (mode) {
            FindMode.PLAIN -> plain(query)
            FindMode.REGEX -> if (BrowserFindRegexShape.fits(query)) unicodeShorthands(query) else return null
        }
        return try {
            Pattern.compile(source, Pattern.CASE_INSENSITIVE)
        } catch (_: PatternSyntaxException) {
            null
        } catch (_: StackOverflowError) {
            // A pattern nested thousands deep: no answer is better than a crash.
            null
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

    /** Unicode's word characters: letters, marks, decimal digits and connector punctuation. */
    private const val WORD_CHARS = "\\p{L}\\p{M}\\p{Nd}\\p{Pc}"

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
