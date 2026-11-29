package org.ntust.app.tigerduck.browser

/**
 * Word characters as find reads them: Unicode's letters, marks, decimal digits and connector
 * punctuation, as the iPhone's ICU reads `\w`, so a Chinese character and a full-width digit are
 * word characters and `_` is one. Also the kind of character an expression's atom matches, for
 * [BrowserFindRegexShape]: only [WORD]s, only [OTHER]s, or [EITHER].
 */
internal object BrowserFindWords {
    const val WORD = 1
    const val OTHER = 2
    const val EITHER = 3

    /** The word characters, as an RE2 class's contents. */
    const val WORD_CHARS = "\\p{L}\\p{M}\\p{Nd}\\p{Pc}"

    fun isWord(codePoint: Int): Boolean {
        if (Character.isLetter(codePoint)) return true
        val type = Character.getType(codePoint)
        return type == Character.NON_SPACING_MARK.toInt() || type == Character.ENCLOSING_MARK.toInt() ||
            type == Character.COMBINING_SPACING_MARK.toInt() || type == Character.DECIMAL_DIGIT_NUMBER.toInt() ||
            type == Character.CONNECTOR_PUNCTUATION.toInt()
    }

    fun maskOf(codePoint: Int): Int = if (isWord(codePoint)) WORD else OTHER

    /** Whether [text] has a word boundary at [index]: a word character on one side of it and not the other. */
    fun isBoundary(text: CharSequence, index: Int): Boolean {
        val before = index > 0 && isWord(Character.codePointBefore(text, index))
        val after = index < text.length && isWord(Character.codePointAt(text, index))
        return before != after
    }

    /** What an escape or a class matches ([mask]), where it ends, and the one character it is, if it is one. */
    class Read(val mask: Int, val end: Int, val codePoint: Int? = null)

    /**
     * The escape at [start], a backslash, as RE2 reads it once [BrowserFindPattern] has rewritten
     * `\d`, `\w`, `\s` and their negations to Unicode's: in a class ([inClass]) `\W` and `\S` stay
     * ASCII's, under which a Chinese character is no word character, so either kind.
     */
    fun escapeAt(text: String, start: Int, inClass: Boolean = false): Read {
        var at = start + 1
        if (at >= text.length) return Read(EITHER, text.length)
        val c = text.codePointAt(at)
        at += Character.charCount(c)
        return when (c) {
            'd'.code, 'w'.code -> Read(WORD, at)
            's'.code -> Read(OTHER, at)
            'W'.code -> Read(if (inClass) EITHER else OTHER, at)
            'D'.code, 'S'.code, 'C'.code -> Read(EITHER, at)
            'p'.code, 'P'.code -> property(text, at, negated = c == 'P'.code)
            'x'.code -> hex(text, at)
            in '0'.code..'7'.code -> {
                var end = at
                while (end < at + 2 && end < text.length && text[end] in '0'..'7') end++
                character(text.substring(at - 1, end).toInt(8), end)
            }
            'a'.code -> character(7, at)
            'f'.code -> character(12, at)
            't'.code -> character(9, at)
            'n'.code -> character(10, at)
            'r'.code -> character(13, at)
            'v'.code -> character(11, at)
            // Punctuation, escaped to be itself.
            else -> character(c, at)
        }
    }

    /** The class at [start], `[`, as RE2 reads it: a `]` first is its own, and `[:alpha:]` is ASCII's. */
    fun classAt(text: String, start: Int): Read {
        var at = start + 1
        val negated = text.startsWith("^", at)
        if (negated) at++
        var mask = 0
        var first = true
        while (at < text.length && (text[at] != ']' || first)) {
            first = false
            val posix = if (text.startsWith("[:", at)) text.indexOf(":]", at + 2) else -1
            if (posix >= 0) {
                mask = mask or posixMask(text.substring(at + 2, posix))
                at = posix + 2
                continue
            }
            val item = itemAt(text, at)
            at = item.end
            if (item.codePoint != null && text.startsWith("-", at) && at + 1 < text.length && text[at + 1] != ']') {
                val upper = itemAt(text, at + 1)
                at = upper.end
                mask = mask or (upper.codePoint?.let { rangeMask(item.codePoint, it) } ?: EITHER)
            } else {
                mask = mask or item.mask
            }
        }
        if (at < text.length) at++
        // A negated class holds what the class does not: some of either kind, as a rule.
        return Read(if (negated || mask == 0) EITHER else mask, at)
    }

    private fun itemAt(text: String, at: Int): Read =
        if (text[at] == '\\') escapeAt(text, at, inClass = true) else character(text.codePointAt(at), at + Character.charCount(text.codePointAt(at)))

    private fun character(codePoint: Int, end: Int) = Read(maskOf(codePoint), end, codePoint)

    private fun rangeMask(low: Int, high: Int): Int {
        if (low > high) return EITHER
        var mask = 0
        for (codePoint in low..high) {
            mask = mask or maskOf(codePoint)
            if (mask == EITHER) break
        }
        return mask
    }

    /** `\x41` or `\x{41}`. */
    private fun hex(text: String, at: Int): Read {
        val braced = text.startsWith("{", at)
        val end = if (braced) text.indexOf('}', at).let { if (it < 0) text.length else it } else minOf(at + 2, text.length)
        val digits = text.substring(if (braced) at + 1 else at, end)
        val codePoint = digits.toIntOrNull(16)?.takeIf { it in 0..Character.MAX_CODE_POINT }
        val next = if (braced) minOf(end + 1, text.length) else end
        return codePoint?.let { character(it, next) } ?: Read(EITHER, next)
    }

    /** `\pL`, `\p{Han}`, `\p{^Lu}` or their `\P`: a general category of one kind, or [EITHER]. */
    private fun property(text: String, at: Int, negated: Boolean): Read {
        val braced = text.startsWith("{", at)
        val end = if (braced) text.indexOf('}', at).let { if (it < 0) text.length else it } else minOf(at + 1, text.length)
        var name = text.substring(if (braced) at + 1 else at, end)
        var not = negated
        if (name.startsWith("^")) {
            name = name.drop(1)
            not = !not
        }
        val next = if (braced) minOf(end + 1, text.length) else end
        val mask = when (name) {
            in WORD_CATEGORIES -> WORD
            in OTHER_CATEGORIES -> OTHER
            else -> EITHER
        }
        return Read(if (not) EITHER else mask, next)
    }

    private fun posixMask(name: String): Int = when (name) {
        "alnum", "alpha", "digit", "word", "upper", "lower", "xdigit" -> WORD
        "blank", "space", "cntrl" -> OTHER
        else -> EITHER
    }

    private val WORD_CATEGORIES = setOf("L", "Lu", "Ll", "Lt", "Lm", "Lo", "M", "Mn", "Mc", "Me", "Nd", "Pc")
    private val OTHER_CATEGORIES = setOf(
        "Z", "Zs", "Zl", "Zp", "S", "Sm", "Sc", "Sk", "So", "C", "Cc", "Cf", "Co", "Cs",
        "Pd", "Ps", "Pe", "Pi", "Pf", "Po", "Nl", "No",
    )
}
