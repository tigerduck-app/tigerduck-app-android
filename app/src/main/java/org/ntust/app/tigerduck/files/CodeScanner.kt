package org.ntust.app.tigerduck.files

/** Goes through [text] once, by its language's [grammar], and adds what it finds to [spans]. */
internal class CodeScanner(private val text: String, private val grammar: CodeGrammar, private val spans: CodeSpans.Builder) {

    /** Whether only blanks, or what [CodeGrammar.keysAfter] lists, came before on this line. */
    private var atLineStart = true

    fun scan() {
        var at = 0
        while (at < text.length) {
            val c = text[at]
            if (c == '\n') {
                atLineStart = true
                at++
                continue
            }
            val end = comment(at) ?: string(at) ?: mark(at) ?: number(at) ?: word(at)
            if (end != null) {
                atLineStart = false
                at = end
            } else {
                if (c in grammar.keysAfter) atLineStart = true else if (!c.isWhitespace()) atLineStart = false
                at++
            }
        }
    }

    private fun comment(at: Int): Int? {
        val block = grammar.blockComments.firstOrNull { text.startsWith(it.open, at) && (!it.ownLine || standsAlone(at, it.open)) }
        val end = when {
            block != null -> if (block.nests) nestedEnd(block, at) else text.after(block.close, at + block.open.length)
            grammar.lineComments.none { text.startsWith(it, at, ignoreCase = true) } -> return null
            grammar.spacedComments && !followsSpace(at) -> return null
            else -> text.lineEnd(at)
        }
        spans.add(at, end, CodeToken.COMMENT)
        return end
    }

    /** Whether [mark] at [at] is all its line holds, as MATLAB's `%{` has to be. */
    private fun standsAlone(at: Int, mark: String): Boolean {
        if (!atLineStart) return false
        var next = at + mark.length
        while (next < text.length && text[next] != '\n') if (!text[next++].isWhitespace()) return false
        return true
    }

    private fun followsSpace(at: Int) = at == 0 || text[at - 1].isWhitespace()

    private fun nestedEnd(block: CodeGrammar.Block, start: Int): Int {
        var depth = 1
        var at = start + block.open.length
        while (at < text.length) {
            when {
                text.startsWith(block.close, at) -> {
                    at += block.close.length
                    if (--depth == 0) return at
                }
                text.startsWith(block.open, at) -> {
                    at += block.open.length
                    depth++
                }
                else -> at++
            }
        }
        return at
    }

    private fun string(at: Int): Int? {
        val quote = grammar.quotes.firstOrNull { text.startsWith(it.open, at) } ?: return null
        if (quote.open == "'" && grammar.primes && followsOperand(at)) return null
        val end = if (quote.open == "'" && grammar.lifetimes) characterEnd(at) ?: return null else stringEnd(quote, at)
        val token = if (grammar.quotedKeys && nextIs(':', end)) CodeToken.ATTRIBUTE else CodeToken.STRING
        spans.add(at, end, token)
        return end
    }

    private fun stringEnd(quote: CodeGrammar.Quote, start: Int): Int {
        var at = start + quote.open.length
        while (at < text.length) {
            val c = text[at]
            when {
                quote.escapes && c == '\\' -> at = minOf(at + 2, text.length)
                text.startsWith(quote.close, at) -> return at + quote.close.length
                c == '\n' && !quote.spansLines -> return at
                else -> at++
            }
        }
        return at
    }

    /** Where the one character the `'` at [start] opens ends, `'a'` or `'\n'`; null when it opens none. */
    private fun characterEnd(start: Int): Int? {
        val first = text.getOrNull(start + 1) ?: return null
        val closes = when {
            first == '\\' -> (start + 3..start + MAX_ESCAPE).firstOrNull { text.getOrNull(it) == '\'' }
            first.isHighSurrogate() -> start + 3
            else -> start + 2
        }
        return closes?.takeIf { text.getOrNull(it) == '\'' }?.plus(1)
    }

    /** Whether a `'` at [at] follows something it transposes, or sits inside a word. */
    private fun followsOperand(at: Int): Boolean {
        val before = text.getOrNull(at - 1) ?: return false
        return before.isLetterOrDigit() || before in "_)]}'."
    }

    private fun nextIs(c: Char, from: Int): Boolean {
        var at = from
        while (at < text.length && (text[at] == ' ' || text[at] == '\t')) at++
        return at < text.length && text[at] == c
    }

    /** A directive, an annotation, a variable or a command: a word with its mark before it. */
    private fun mark(at: Int): Int? {
        val c = text[at]
        val token = when {
            c == grammar.directive && atLineStart -> CodeToken.META
            c == grammar.annotation -> CodeToken.META
            c == grammar.variable -> CodeToken.ATTRIBUTE
            c == grammar.command -> CodeToken.KEYWORD
            else -> return null
        }
        var end = at + 1
        if (token == CodeToken.META) while (end < text.length && text[end] == ' ') end++
        val word = end
        while (end < text.length && isWord(text[end])) end++
        if (end == word) return null
        spans.add(at, end, token)
        return if (c == grammar.directive) includedPath(word, end) else end
    }

    /** Past `<stdio.h>` too, when the directive from [word] to [end] is an include of one. */
    private fun includedPath(word: Int, end: Int): Int {
        if (!(text.startsWith("include", word) || text.startsWith("import", word)) || !nextIs('<', end)) return end
        val open = text.indexOf('<', end)
        val close = (open + 1 until text.length).firstOrNull { text[it] == '>' || text[it] == '\n' }
        if (close == null || text[close] != '>') return end
        spans.add(open, close + 1, CodeToken.STRING)
        return close + 1
    }

    private fun number(at: Int): Int? {
        if (text[at] !in '0'..'9') return null
        val hex = text.startsWith("0x", at, ignoreCase = true)
        var end = at + 1
        while (end < text.length) {
            val c = text[end]
            val next = text.getOrNull(end + 1)
            val goesOn = when {
                c.isAsciiLetterOrDigit() || c == '_' -> true
                c == '.' -> next != null && next in '0'..'9'
                c == '\'' -> grammar.quotedDigits && next != null && next.isAsciiLetterOrDigit()
                c == '-' || c == '+' -> !hex && text[end - 1] in "eE" && next != null && next in '0'..'9'
                else -> false
            }
            if (!goesOn) break
            end++
        }
        spans.add(at, end, CodeToken.NUMBER)
        return end
    }

    private fun Char.isAsciiLetterOrDigit() = this in '0'..'9' || this in 'a'..'z' || this in 'A'..'Z'

    private fun word(at: Int): Int? {
        if (!text[at].isLetter() && text[at] != '_') return null
        var end = at + 1
        while (end < text.length && isWord(text[end])) end++
        val word = text.substring(at, end).let { if (grammar.ignoresCase) it.lowercase() else it }
        when {
            atLineStart && grammar.keySeparator != null && nextIs(grammar.keySeparator, end) -> spans.add(at, end, CodeToken.ATTRIBUTE)
            word in grammar.keywords && (atLineStart || !grammar.keywordsLeadLines) -> spans.add(at, end, CodeToken.KEYWORD)
        }
        return end
    }

    private fun isWord(c: Char) = c.isLetterOrDigit() || c == '_' || c in grammar.wordExtras

    private companion object {
        /** How far a character written as an escape reaches: `'\u{10FFFF}'`. */
        const val MAX_ESCAPE = 11
    }
}
