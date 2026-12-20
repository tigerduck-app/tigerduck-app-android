package org.ntust.app.tigerduck.network.moodle

import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import java.net.URI

/** Writes Moodle HTML as Markdown for [MoodleHtmlText.markdown]; see there. */
internal class MarkdownWriter(
    private val baseUrl: String,
    private val style: MoodleHtmlText.Style,
    /**
     * The lists and quotes around what is written. The Markdown renderer draws each level inside
     * the last, indented further each time, on the main thread, and its parse of quotes nested a
     * few hundred deep takes seconds; so a list or quote deeper than [MAXIMUM_NESTING] is written
     * as the blocks it holds. As iOS (tigerduck-app/tigerduck-app#758).
     */
    private val nesting: Int = 0,
) {
    private val nested: MarkdownWriter get() = MarkdownWriter(baseUrl, style, nesting + 1)

    /** The Markdown blocks of [element]'s children; inline runs between blocks become paragraphs. */
    fun blocks(element: Element): List<String> {
        val result = mutableListOf<String>()
        val paragraph = StringBuilder()
        fun endParagraph() {
            val text = paragraph.toString().trim()
            if (text.isNotEmpty()) result += text
            paragraph.setLength(0)
        }
        for (child in element.childNodes()) {
            if (child is TextNode) {
                appendText(child.wholeText, paragraph)
                continue
            }
            if (child !is Element) continue
            val tag = child.tagName().lowercase()
            if (tag in MoodleHtmlText.SKIPPED_TAGS) continue
            val level = headingLevel(tag)
            val pageBlock = if (style == MoodleHtmlText.Style.PAGE_TEXT) pageBlock(child, tag) else null
            when {
                pageBlock != null -> {
                    endParagraph()
                    if (pageBlock.isNotEmpty()) result += pageBlock
                }
                // An embed with no source keeps its fallback content.
                tag in BLOCK_TAGS || style == MoodleHtmlText.Style.PAGE_TEXT && tag in EMBED_TAGS -> {
                    endParagraph()
                    result += blocks(child)
                }
                level != null -> {
                    endParagraph()
                    val text = inline(child).trim()
                    if (text.isNotEmpty()) result += "#".repeat(level) + " " + text
                }
                (tag == "ul" || tag == "ol" || tag == "blockquote") && nesting >= MAXIMUM_NESTING -> {
                    endParagraph()
                    result += blocks(child)
                }
                tag == "ul" || tag == "ol" -> {
                    endParagraph()
                    val list = nested.list(child, ordered = tag == "ol")
                    if (list.isNotEmpty()) result += list
                }
                tag == "blockquote" -> {
                    endParagraph()
                    val quoted = nested.blocks(child).joinToString("\n\n")
                    if (quoted.isNotEmpty()) {
                        result += quoted.split("\n").joinToString("\n") { if (it.isEmpty()) ">" else "> $it" }
                    }
                }
                tag == "pre" -> {
                    endParagraph()
                    val code = child.wholeText()
                    if (code.isNotBlank()) {
                        // Longer than any run of backticks inside, so a fence in the code cannot end it.
                        val longestRun = Regex("`+").findAll(code).maxOfOrNull { it.value.length } ?: 0
                        val fence = "`".repeat(maxOf(3, longestRun + 1))
                        result += fence + "\n" + code.trim('\n', '\r') + "\n" + fence
                    }
                }
                tag == "hr" -> {
                    endParagraph()
                    result += "---"
                }
                tag == "br" -> paragraph.append("  \n")
                else -> paragraph.append(inline(child))
            }
        }
        endParagraph()
        return result
    }

    /** Text in a paragraph: collapsed, escaped, and escaped again where it opens a line. */
    private fun appendText(raw: String, paragraph: StringBuilder) {
        var text = MoodleHtmlText.collapsedKeepingEdges(raw)
        val opensLine = paragraph.isEmpty() || paragraph.endsWith("\n")
        if (opensLine) {
            text = text.trimStart(' ')
            if (text.isEmpty()) return
            paragraph.append(MoodleHtmlText.escapedLineStart(MoodleHtmlText.escaped(text)))
        } else {
            paragraph.append(MoodleHtmlText.escaped(text))
        }
    }

    private fun inline(element: Element): String {
        val tag = element.tagName().lowercase()
        if (style == MoodleHtmlText.Style.PAGE_TEXT && tag in EMBED_TAGS) embed(element)?.let { return it }
        when (tag) {
            "br" -> return "  \n"
            "img" -> return image(element)
            "code", "kbd", "samp", "tt" -> {
                val code = MoodleHtmlText.collapsedKeepingEdges(element.text())
                return if (code.isBlank() || code.contains('`')) MoodleHtmlText.escaped(code) else "`$code`"
            }
        }
        val content = StringBuilder()
        for (child in element.childNodes()) {
            if (child is TextNode) {
                content.append(MoodleHtmlText.escaped(MoodleHtmlText.collapsedKeepingEdges(child.wholeText)))
            } else if (child is Element && child.tagName().lowercase() !in MoodleHtmlText.SKIPPED_TAGS) {
                content.append(inline(child))
            }
        }
        return when (tag) {
            "strong", "b" -> wrapped(content.toString(), "**")
            "em", "i", "cite" -> wrapped(content.toString(), "*")
            "a" -> link(content.toString(), element.attr("href"))
            else -> content.toString()
        }
    }

    /** `**text**` with the spaces at its edges moved outside, which emphasis needs to open and close. */
    private fun wrapped(content: String, marker: String): String {
        val text = content.trim(' ')
        if (text.isEmpty()) return content
        val leading = if (content.startsWith(" ")) " " else ""
        val trailing = if (content.endsWith(" ")) " " else ""
        return leading + marker + text + marker + trailing
    }

    private fun link(content: String, href: String): String {
        val url = linkUrl(href, baseUrl) ?: return content
        val text = content.trim(' ')
        val label = text.ifEmpty { MoodleHtmlText.escaped(url) }
        return "[$label](${destination(url)})"
    }

    private fun image(element: Element): String {
        val source = element.attr("src")
        val url = linkUrl(source, baseUrl) ?: return ""
        if (url.startsWith("mailto:", ignoreCase = true)) return ""
        val alt = MoodleHtmlText.collapsedKeepingEdges(element.attr("alt")).trim(' ')
        val name = alt.ifEmpty {
            val last = url.substringBefore('?').substringAfterLast('/')
            runCatching { java.net.URLDecoder.decode(last, "UTF-8") }.getOrDefault(last)
        }
        val label = MoodleHtmlText.escaped(name.ifEmpty { url })
        // The source as written, before resolving it took any dot segment out, and as resolved.
        val inline = !MoodleInlineImage.hasUnsafePath(source.trim().replace(" ", "%20")) && MoodleInlineImage.isFileSource(url)
        // Its alt text alone, which names it to TalkBack; none falls back to the Image label.
        if (style == MoodleHtmlText.Style.PAGE_TEXT && inline) return "![${MoodleHtmlText.escaped(alt)}](${destination(url)})"
        return "[$label](${destination(url)})"
    }

    /** On the page, a table's rows as lines of their cells, or an embed as a link to its source; null for anything else. */
    private fun pageBlock(element: Element, tag: String): String? = when (tag) {
        // Its caption first, as its preview reads it, then each row's cells, every line safe to start one.
        "table" -> (element.children().filter { it.tagName().lowercase() == "caption" }.map(::cellText) +
            element.select("tr").mapNotNull { row ->
                row.children().filter { it.tagName().lowercase() in TABLE_CELLS }
                    .map(::cellText)
                    .filter { it.isNotEmpty() }
                    .takeIf { it.isNotEmpty() }
                    ?.joinToString(" · ")
            }).filter { it.isNotEmpty() }.joinToString("  \n") { escapedRowStart(it) }
        in EMBED_TAGS -> embed(element)
        else -> null
    }

    /** A cell's (or a caption's) text on one line: its blocks and line breaks as spaces, as its preview reads them. */
    private fun cellText(cell: Element): String =
        blocks(cell).joinToString(" ").replace("  \n", " ").replace('\n', ' ').trim()

    /** [line] with what would open a heading, a quote, a list or a thematic break at its start escaped. */
    private fun escapedRowStart(line: String): String =
        if (line.startsWith("#") || line.startsWith(">")) "\\$line" else MoodleHtmlText.escapedLineStart(line)

    /** An embed's source as a link, named by its title or else its address; null without a source. */
    private fun embed(element: Element): String? {
        val source = listOf("src", "data").map(element::attr).firstOrNull { it.isNotEmpty() }
            ?: element.selectFirst("source[src]")?.attr("src").orEmpty()
        val url = linkUrl(source, baseUrl) ?: return null
        val title = MoodleHtmlText.collapsedKeepingEdges(element.attr("title")).trim(' ')
        return "[${MoodleHtmlText.escaped(title.ifEmpty { url })}](${destination(url)})"
    }

    /**
     * [url] as a bare link destination, with what would end or break one percent-encoded. The
     * angle-bracket form, which needs none of this, is not one the app's Markdown renderer reads.
     */
    private fun destination(url: String): String = buildString {
        for (c in url) {
            when (c) {
                ' ' -> append("%20")
                '(' -> append("%28")
                ')' -> append("%29")
                '<' -> append("%3C")
                '>' -> append("%3E")
                else -> append(c)
            }
        }
    }

    private fun list(element: Element, ordered: Boolean): String {
        val lines = mutableListOf<String>()
        // CommonMark numbers a list with at most nine digits.
        var number = (element.attr("start").toIntOrNull() ?: 1).coerceIn(0, 999_999_000)
        for (item in element.children()) {
            if (item.tagName().lowercase() != "li") continue
            val marker = if (ordered) "$number. " else "- "
            val content = blocks(item).joinToString("\n")
            val pad = " ".repeat(marker.length)
            content.split("\n").forEachIndexed { index, line ->
                lines += if (index == 0) marker + line else if (line.isEmpty()) "" else pad + line
            }
            if (content.isEmpty()) lines[lines.lastIndex] = marker.trim()
            number++
        }
        return lines.joinToString("\n")
    }

    companion object {
        const val MAXIMUM_NESTING = 5

        /** A list item among them for a list past [MAXIMUM_NESTING], whose items stay apart. */
        private val BLOCK_TAGS = setOf(
            "p", "div", "section", "article", "main", "aside", "header", "footer", "nav", "center",
            "address", "figure", "figcaption", "table", "thead", "tbody", "tfoot", "tr", "td", "th",
            "dl", "dt", "dd", "form", "fieldset", "details", "summary", "li",
        )

        private val EMBED_TAGS = setOf("iframe", "video", "audio", "object", "embed")
        private val TABLE_CELLS = setOf("td", "th")

        fun separatesText(tag: String): Boolean =
            tag in BLOCK_TAGS || headingLevel(tag) != null ||
                tag in setOf("ul", "ol", "li", "blockquote", "pre", "hr")

        fun headingLevel(tag: String): Int? {
            if (tag.length != 2 || tag[0] != 'h') return null
            return tag[1].digitToIntOrNull()?.takeIf { it in 1..6 }
        }

        /** The link [href] names, made absolute against [baseUrl], when it is http, https or mailto. */
        fun linkUrl(href: String, baseUrl: String): String? {
            val trimmed = href.trim()
            if (trimmed.isEmpty()) return null
            if (trimmed.startsWith("mailto:", ignoreCase = true)) return trimmed
            val resolved = runCatching { URI(baseUrl).resolve(trimmed.replace(" ", "%20")) }.getOrNull()
                ?: runCatching { java.net.URL(java.net.URL(baseUrl), trimmed).toURI() }.getOrNull()
                ?: return null
            val scheme = resolved.scheme?.lowercase() ?: return null
            if (scheme !in setOf("http", "https", "mailto")) return null
            return if (scheme == "mailto") resolved.toString() else MoodleCredentialScrub.stripped(resolved.toString())
        }
    }
}
