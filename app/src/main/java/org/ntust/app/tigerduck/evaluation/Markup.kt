package org.ntust.app.tigerduck.evaluation

import org.jsoup.parser.Parser

/**
 * Reads the school's markup as an HTML tokenizer does, start and end tags and text in page order,
 * without building a tree: the pages close elements they never opened. As the iPhone's `Markup`.
 */
internal object Markup {
    sealed interface Event {
        data class Start(val tag: String, val attributes: Map<String, String>) : Event
        data class End(val tag: String) : Event
        data class Text(val text: String) : Event
    }

    private val COMMENT = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
    private val TAG = Regex("<[^>]+>")

    fun unixLines(html: String): String = html.replace("\r\n", "\n").replace("\r", "\n")

    fun withoutComments(html: String): String = html.replace(COMMENT, "")

    /** Character references read as a browser reads them in text, as the iPhone's SwiftSoup does. */
    fun unescape(text: String): String = if ('&' in text) Parser.unescapeEntities(text, false) else text

    /** Every run of white space as one space, none at either end. */
    fun collapsed(text: String): String {
        val out = StringBuilder(text.length)
        var gap = false
        for (char in text) {
            if (char.isWhitespace()) {
                gap = out.isNotEmpty()
            } else {
                if (gap) out.append(' ')
                gap = false
                out.append(char)
            }
        }
        return out.toString()
    }

    /** A fragment's text: its tags as spaces, its references read, its white space collapsed. */
    fun text(fragment: String): String = collapsed(unescape(fragment.replace(TAG, " ")))

    fun events(html: String): List<Event> = Tokenizer(html).run()

    private class Tokenizer(private val html: String) {
        private val events = ArrayList<Event>()
        private val count = html.length
        private var index = 0
        private var textStart = 0

        fun run(): List<Event> {
            while (index < count) {
                if (html[index] != '<' || index + 1 >= count) {
                    index++
                    continue
                }
                val next = html[index + 1]
                when {
                    html.startsWith("<!--", index) -> {
                        flush(index)
                        index = find("-->", index + 4)?.let { it + 3 } ?: count
                        textStart = index
                    }
                    next == '!' || next == '?' -> {
                        flush(index)
                        index = find(">", index)?.let { it + 1 } ?: count
                        textStart = index
                    }
                    next == '/' -> endTag()
                    next < '\u0080' && next.isLetter() -> startTag()
                    else -> index++
                }
            }
            flush(count)
            return events
        }

        private fun endTag() {
            var cursor = index + 2
            while (cursor < count && isName(html[cursor])) cursor++
            if (cursor == index + 2) {
                index++
                return
            }
            flush(index)
            events += Event.End(html.substring(index + 2, cursor).lowercase())
            index = find(">", cursor)?.let { it + 1 } ?: count
            textStart = index
        }

        private fun startTag() {
            var cursor = index + 1
            while (cursor < count && isName(html[cursor])) cursor++
            val tag = html.substring(index + 1, cursor).lowercase()
            val attributes = LinkedHashMap<String, String>()
            while (cursor < count && html[cursor] != '>') {
                if (isSpace(html[cursor]) || html[cursor] == '/') {
                    cursor++
                    continue
                }
                val nameStart = cursor
                while (cursor < count && !isSpace(html[cursor]) && html[cursor] !in "=>/") cursor++
                val name = html.substring(nameStart, cursor).lowercase()
                while (cursor < count && isSpace(html[cursor])) cursor++
                var value = ""
                if (cursor < count && html[cursor] == '=') {
                    cursor++
                    while (cursor < count && isSpace(html[cursor])) cursor++
                    if (cursor < count && (html[cursor] == '"' || html[cursor] == '\'')) {
                        val end = html.indexOf(html[cursor], cursor + 1).takeIf { it >= 0 } ?: count
                        value = html.substring(cursor + 1, end)
                        cursor = minOf(end + 1, count)
                    } else {
                        val valueStart = cursor
                        while (cursor < count && !isSpace(html[cursor]) && html[cursor] != '>') cursor++
                        value = html.substring(valueStart, cursor)
                    }
                }
                if (name.isNotEmpty()) attributes[name] = unescape(value)
            }
            flush(index)
            events += Event.Start(tag, attributes)
            index = minOf(cursor + 1, count)
            textStart = index
            if (tag == "script" || tag == "style") {
                // Raw text: nothing inside is a tag, and no reference is read.
                val end = html.indexOf("</$tag", index, ignoreCase = true).takeIf { it >= 0 } ?: count
                if (end > index) events += Event.Text(html.substring(index, end))
                index = end
                textStart = end
            }
        }

        private fun flush(end: Int) {
            if (end > textStart) events += Event.Text(unescape(html.substring(textStart, end)))
        }

        private fun find(needle: String, from: Int): Int? = html.indexOf(needle, from).takeIf { it >= 0 }

        private fun isName(char: Char) = char < '\u0080' && (char.isLetter() || char in '0'..'9')

        private fun isSpace(char: Char) = char == ' ' || char == '\n' || char == '\t' || char == '\u000C'
    }
}
