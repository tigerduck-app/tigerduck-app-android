package org.ntust.app.tigerduck.network.moodle

/** What the page of a label or summary reads back from the Markdown it wrote ([MoodleHtmlText.Style.PAGE_TEXT]). */
object MoodlePageMarkdown {
    /**
     * The page's Markdown for [html], each image's address marked with its place among the page's
     * images (`#moodle-image-N`, any fragment of its own dropped), so two images of one address keep
     * their own alt text. The marker never reaches the network ([address]). [ensureActive] throws
     * once the caller has gone, which stops the write.
     */
    fun of(html: String, ensureActive: () -> Unit = {}): String {
        var count = 0
        val markdown = MoodleHtmlText.markdown(html, MoodleSite.origin, MoodleHtmlText.Style.PAGE_TEXT, MarkdownWriter.Run(ensureActive))
        return PAGE_IMAGE.replace(markdown) { match ->
            count++
            "![${match.groupValues[1]}](${match.groupValues[2].substringBefore('#')}$MARKER$count)"
        }
    }

    /** The image's address [link] names, without its place's marker: what is fetched and opened. */
    fun address(link: String): String = link.substringBefore(MARKER)

    private const val MARKER = "#moodle-image-"

    /** Each image's alt text in [markdown] the page wrote ([MoodleHtmlText.Style.PAGE_TEXT]), by its address; the first wins. */
    fun imageAlts(markdown: String): Map<String, String> {
        val alts = LinkedHashMap<String, String>()
        for (match in PAGE_IMAGE.findAll(markdown)) {
            alts.putIfAbsent(match.groupValues[2], match.groupValues[1].replace(ESCAPE) { it.groupValues[1] })
        }
        return alts
    }

    private val PAGE_IMAGE = Regex("""!\[((?:\\.|[^\\\]])*)]\(([^)\s]+)\)""")
    private val ESCAPE = Regex("""\\(.)""")
}
