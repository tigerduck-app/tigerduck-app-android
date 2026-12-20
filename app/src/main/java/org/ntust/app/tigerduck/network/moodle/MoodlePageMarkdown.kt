package org.ntust.app.tigerduck.network.moodle

/** What the page of a label or summary reads back from the Markdown it wrote ([MoodleHtmlText.Style.PAGE_TEXT]). */
object MoodlePageMarkdown {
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
