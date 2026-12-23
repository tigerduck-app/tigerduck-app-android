package org.ntust.app.tigerduck.files

/** What a stretch of source code is, for its color. */
enum class CodeToken { COMMENT, STRING, NUMBER, KEYWORD, META, ATTRIBUTE, ADDED, REMOVED }

/** The colored stretches of a text, in order and never overlapping. */
class CodeSpans private constructor(private val starts: IntArray, private val ends: IntArray, private val tokens: ByteArray) {
    val size: Int get() = starts.size

    fun start(index: Int): Int = starts[index]
    fun end(index: Int): Int = ends[index]
    fun token(index: Int): CodeToken = CodeToken.entries[tokens[index].toInt()]

    /** Each span touching the text from [start] to [end], cut to it and counted from [start]. */
    fun within(start: Int, end: Int, span: (start: Int, end: Int, token: CodeToken) -> Unit) {
        // The first span that ends past start.
        var low = 0
        var high = size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (ends[middle] <= start) low = middle + 1 else high = middle
        }
        while (low < size && starts[low] < end) {
            span(maxOf(starts[low], start) - start, minOf(ends[low], end) - start, token(low))
            low++
        }
    }

    class Builder {
        private var starts = IntArray(256)
        private var ends = IntArray(256)
        private var tokens = ByteArray(256)
        private var size = 0

        fun add(start: Int, end: Int, token: CodeToken) {
            if (end <= start) return
            val code = token.ordinal.toByte()
            if (size > 0 && ends[size - 1] == start && tokens[size - 1] == code) {
                ends[size - 1] = end
                return
            }
            if (size == starts.size) {
                starts = starts.copyOf(size * 2)
                ends = ends.copyOf(size * 2)
                tokens = tokens.copyOf(size * 2)
            }
            starts[size] = start
            ends[size] = end
            tokens[size++] = code
        }

        fun build() = CodeSpans(starts.copyOf(size), ends.copyOf(size), tokens.copyOf(size))
    }

    companion object {
        val NONE = Builder().build()
    }
}

/**
 * Colors source code: comments, strings, numbers, keywords and the few marks a language adds. The
 * iPhone runs highlight.js for this. Here a small scanner does it, so that no script engine or
 * WebView ever sees a file someone sent: it goes through the text once, front to back, with no
 * regular expression to run away on, and nothing in the file is ever run.
 */
object CodeHighlighter {

    fun knows(language: String): Boolean = language == "xml" || language == "diff" || CodeGrammars.of(language) != null

    /** The spans of [text], written in [language]; none for a language it doesn't know. */
    fun highlight(text: String, language: String): CodeSpans {
        val spans = CodeSpans.Builder()
        when (language) {
            "xml" -> scanXml(text, spans)
            "diff" -> scanDiff(text, spans)
            else -> CodeGrammars.of(language)?.let { CodeScanner(text, it, spans).scan() }
        }
        return spans.build()
    }

    private fun scanDiff(text: String, spans: CodeSpans.Builder) {
        var start = 0
        while (start < text.length) {
            val end = text.lineEnd(start)
            when {
                DIFF_HEADERS.any { text.startsWith(it, start) } -> CodeToken.META
                text.startsWith("@@", start) -> CodeToken.KEYWORD
                text[start] == '+' -> CodeToken.ADDED
                text[start] == '-' -> CodeToken.REMOVED
                else -> null
            }?.let { spans.add(start, end, it) }
            start = end + 1
        }
    }

    private val DIFF_HEADERS = listOf("+++ ", "--- ", "diff ", "index ", "Index: ")

    private fun scanXml(text: String, spans: CodeSpans.Builder) {
        var at = 0
        while (true) {
            val start = text.indexOf('<', at)
            if (start < 0) return
            at = when {
                text.startsWith("<!--", start) -> text.after("-->", start + 4).also { spans.add(start, it, CodeToken.COMMENT) }
                text.startsWith("<![CDATA[", start) -> text.after("]]>", start + 9).also { spans.add(start, it, CodeToken.STRING) }
                text.startsWith("<?", start) -> text.after("?>", start + 2).also { spans.add(start, it, CodeToken.META) }
                text.startsWith("<!", start) -> text.after(">", start + 2).also { spans.add(start, it, CodeToken.META) }
                else -> scanTag(text, start, spans)
            }
        }
    }

    /** Colors the tag that opens at [start], and says where it ends. */
    private fun scanTag(text: String, start: Int, spans: CodeSpans.Builder): Int {
        var at = start + 1
        if (at < text.length && text[at] == '/') at++
        while (at < text.length && text[at].isXmlName()) at++
        spans.add(start, at, CodeToken.KEYWORD)
        while (at < text.length) {
            val c = text[at]
            when {
                c == '>' -> return (at + 1).also { spans.add(at, it, CodeToken.KEYWORD) }
                // A tag that never closed, before the next one.
                c == '<' -> return at
                c == '"' || c == '\'' -> at = text.after(c.toString(), at + 1).also { spans.add(at, it, CodeToken.STRING) }
                c.isXmlName() -> {
                    val name = at
                    while (at < text.length && text[at].isXmlName()) at++
                    spans.add(name, at, CodeToken.ATTRIBUTE)
                }
                else -> at++
            }
        }
        return at
    }

    private fun Char.isXmlName() = isLetterOrDigit() || this == '_' || this == '-' || this == ':' || this == '.'
}

/** Where the line [from] is on ends: at its line break, or with the text. */
internal fun String.lineEnd(from: Int): Int = indexOf('\n', from).let { if (it < 0) length else it }

/** Just past the next [close] from [from] on, or the end of the text when there is none. */
internal fun String.after(close: String, from: Int): Int = indexOf(close, from).let { if (it < 0) length else it + close.length }
