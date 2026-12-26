package org.ntust.app.tigerduck.files

/** What [CodeScanner] has to know of a language to color it. */
internal class CodeGrammar(
    keywords: String = "",
    val lineComments: List<String> = emptyList(),
    val blockComments: List<Block> = emptyList(),
    quotes: List<Quote> = listOf(DOUBLE, SINGLE),
    /** SQL's and BASIC's keywords, in any case; [keywords] are then written in lower case. */
    val ignoresCase: Boolean = false,
    /** What a word may hold besides letters, digits and `_`. */
    val wordExtras: String = "",
    /** C's `#`, before a word at a line's start. */
    val directive: Char? = null,
    /** Java's `@`. */
    val annotation: Char? = null,
    /** The shell's `$`. */
    val variable: Char? = null,
    /** TeX's `\`. */
    val command: Char? = null,
    /** After a word at a line's start, makes it a key: YAML's `:`. */
    val keySeparator: Char? = null,
    /** What a key may follow on its line, besides blanks: CSS's `{`. */
    val keysAfter: String = "",
    /** JSON: a string before a `:` is a key. */
    val quotedKeys: Boolean = false,
    /** A comment needs a blank before it, as `$#` in the shell is no comment. */
    val spacedComments: Boolean = false,
    /** A `'` after a word or a bracket opens no string: MATLAB's transpose, an apostrophe in YAML. */
    val primes: Boolean = false,
    /** Rust's `'a`, a `'` that never closes. */
    val lifetimes: Boolean = false,
    /** C++'s `1'000`. */
    val quotedDigits: Boolean = false,
    /** A Dockerfile's instructions, which are plain words elsewhere on a line. */
    val keywordsLeadLines: Boolean = false,
) {
    class Block(val open: String, val close: String, val nests: Boolean = false, val ownLine: Boolean = false)

    /** A string. One that doesn't [spansLines] ends with its line when nothing closes it. */
    class Quote(val open: String, val close: String = open, val escapes: Boolean = true, val spansLines: Boolean = false)

    val keywords: Set<String> = keywords.split(' ').filterTo(HashSet()) { it.isNotEmpty() }

    /** The longest opening first, so `"""` is never read as an empty string and a quote. */
    val quotes: List<Quote> = quotes.sortedByDescending { it.open.length }

    companion object {
        val DOUBLE = Quote("\"")
        val SINGLE = Quote("'")
        val TRIPLE = Quote("\"\"\"", spansLines = true)
        val RAW_TRIPLE = Quote("\"\"\"", escapes = false, spansLines = true)
        val TRIPLE_SINGLE = Quote("'''", spansLines = true)
        val BACKTICK = Quote("`", spansLines = true)
        val C_COMMENT = Block("/*", "*/")
        val NESTED_COMMENT = Block("/*", "*/", nests = true)
    }
}
