package org.ntust.app.tigerduck.network.moodle

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.ntust.app.tigerduck.network.model.moodle.MoodleFile
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.ntust.app.tigerduck.util.MarkdownEmphasis

/**
 * Moodle's HTML, such as an announcement's message, as the app shows it: Markdown for the body,
 * which the Markdown renderer draws, and one line of plain text for a preview. Ported from iOS
 * `MoodleHTMLText`.
 */
object MoodleHtmlText {

    /**
     * The text of [html] with every run of whitespace, line breaks included, as one space: Unicode's
     * whitespace, as iOS's `isWhitespace`, so a thin or no-break space reads as an ordinary one to a
     * search and a preview, and a text of spaces alone is empty.
     */
    fun plainText(html: String): String {
        if (html.isEmpty()) return ""
        val body = runCatching { Jsoup.parseBodyFragment(html).body() }.getOrNull()
            ?: return collapsed(html)
        val text = StringBuilder()
        appendPlainText(body, text, depth = 0)
        return collapsed(text.toString())
    }

    /** How [markdown] writes what a post's text has no use for. */
    enum class Style {
        ANNOUNCEMENT,
        /** Course page text: the site's file images inline, embeds as links and table rows as lines. */
        PAGE_TEXT,
    }

    /**
     * Markdown for [html]: paragraphs, line breaks, headings, lists, quotes, emphasis and links,
     * with the text escaped so it never reads as Markdown. An image becomes a link to it, but in
     * [Style.PAGE_TEXT] one of the site's own files ([MoodleFileUrls.isFileSource]). Links resolve
     * against [baseUrl], lose any Moodle credential ([MoodleCredentialScrub]), and only http, https
     * and mailto ones stay links.
     */
    fun markdown(html: String, baseUrl: String = MoodleSite.origin, style: Style = Style.ANNOUNCEMENT): String =
        markdown(html, baseUrl, style, MarkdownWriter.Run())

    /** [markdown] as one [run] writes it, which may stop it or collect what it wrote. */
    internal fun markdown(html: String, baseUrl: String, style: Style, run: MarkdownWriter.Run): String {
        if (html.isEmpty()) return ""
        val body = runCatching { Jsoup.parseBodyFragment(html).body() }.getOrNull()
            ?: return escaped(collapsed(html))
        return MarkdownEmphasis.written(MarkdownWriter(baseUrl, style, run).blocks(body).joinToString("\n\n"))
    }

    /**
     * [html] with each file Moodle keeps in the text's own area, written `@@PLUGINFILE@@/<path>`,
     * pointing at that file in [files]. An image whose file is not there is left out, and a link
     * keeps only its text.
     */
    fun resolvingPluginFiles(html: String, files: List<MoodleFile>): String {
        if (!html.contains(PLUGIN_FILE_PLACEHOLDER)) return html
        val document = runCatching { Jsoup.parseBodyFragment(html) }.getOrNull() ?: return html
        document.outputSettings().prettyPrint(false)
        val urls = HashMap<String, String>()
        for (file in files) urls.putIfAbsent((file.path ?: "/") + file.name, file.url)
        for (element in document.body().allElements.toList()) {
            for (attribute in listOf("src", "href")) {
                val value = element.attr(attribute)
                if (!value.startsWith(PLUGIN_FILE_PLACEHOLDER)) continue
                val path = value.drop(PLUGIN_FILE_PLACEHOLDER.length).takeWhile { it != '?' && it != '#' }
                val decoded = runCatching { java.net.URLDecoder.decode(path.replace("+", "%2B"), "UTF-8") }.getOrDefault(path)
                val url = urls[decoded] ?: urls[path]
                when {
                    url != null -> element.attr(attribute, url)
                    element.tagName().equals("img", ignoreCase = true) -> element.remove()
                    else -> element.unwrap()
                }
            }
        }
        return document.body().html()
    }

    private const val PLUGIN_FILE_PLACEHOLDER = "@@PLUGINFILE@@"

    /** Past [MarkdownWriter.MAXIMUM_DEPTH] levels down, an element's text is read without recursing. */
    private fun appendPlainText(node: Node, text: StringBuilder, depth: Int) {
        if (depth > MarkdownWriter.MAXIMUM_DEPTH && node is Element) {
            text.append(' ').append(node.text()).append(' ')
            return
        }
        for (child in node.childNodes()) {
            when (child) {
                is TextNode -> text.append(child.wholeText)
                is Element -> {
                    val tag = child.tagName().lowercase()
                    if (tag in SKIPPED_TAGS) continue
                    // A block or a break ends a word even where the HTML has no space around it.
                    val separates = tag == "br" || MarkdownWriter.separatesText(tag)
                    if (separates) text.append(' ')
                    appendPlainText(child, text, depth + 1)
                    if (separates) text.append(' ')
                }
            }
        }
    }

    private fun collapsed(text: String): String =
        text.split(WHITESPACE).filter { it.isNotEmpty() }.joinToString(" ")

    /** Unicode's White_Space: ASCII's, the space separators (no-break ones included), the line and paragraph separators, and next line. */
    private val WHITESPACE = Regex("[\\s\\p{Z}\\u0085]+")

    internal val SKIPPED_TAGS = setOf("script", "style", "head", "title", "noscript", "template")

    internal fun collapsedKeepingEdges(text: String): String {
        val result = StringBuilder()
        var lastWasSpace = false
        for (c in text) {
            if (c.isWhitespace() && c != ' ') {
                if (!lastWasSpace) result.append(' ')
                lastWasSpace = true
            } else {
                result.append(c)
                lastWasSpace = false
            }
        }
        return result.toString()
    }

    /**
     * Backslash-escapes the ASCII punctuation Markdown would read as syntax anywhere in a line; a
     * `!` among it, which would make an image of a link written right after it.
     */
    internal fun escaped(text: String): String {
        val result = StringBuilder()
        for (c in text) {
            if (c in "\\`*_[]<>#|~&!") result.append('\\')
            result.append(c)
        }
        return result.toString()
    }

    /** Escapes what reads as a list item, a heading underline or a thematic break at a line's start. */
    internal fun escapedLineStart(text: String): String {
        val first = text.firstOrNull() ?: return text
        if (first in "-+=") return "\\" + text
        val digits = text.takeWhile { it in '0'..'9' }
        if (digits.isNotEmpty()) {
            val next = text.getOrNull(digits.length)
            if (next == '.' || next == ')') return digits + "\\" + text.drop(digits.length)
        }
        return text
    }
}
