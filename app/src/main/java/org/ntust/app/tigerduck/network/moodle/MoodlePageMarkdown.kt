package org.ntust.app.tigerduck.network.moodle

/** The Markdown of a label's or summary's page ([MoodleHtmlText.Style.PAGE_TEXT]) and what it says of its images. */
object MoodlePageMarkdown {
    /** The page's Markdown, and each image's alt text by its marked address. */
    data class Page(val markdown: String, val alts: Map<String, String>)

    /**
     * The page's Markdown for [html], each image's address marked with its place among the page's
     * images (`#moodle-image-N`, any fragment of its own dropped) as it is written, so two images of
     * one address keep their own alt text and nothing written as code is touched. The marker never
     * reaches the network ([address]). An image inside a link is the link's text, named by its alt
     * text or [imageLabel]. [ensureActive] throws once the caller has gone, which stops the write.
     */
    fun of(html: String, imageLabel: String? = null, ensureActive: () -> Unit = {}): Page {
        val run = MarkdownWriter.Run(ensureActive, marksImages = true, imageLabel = imageLabel)
        val markdown = MoodleHtmlText.markdown(html, MoodleSite.origin, MoodleHtmlText.Style.PAGE_TEXT, run)
        return Page(markdown, run.images.toMap())
    }

    /** The image's address [link] names, without its place's marker: what is fetched and opened. */
    fun address(link: String): String = link.substringBefore(MARKER)

    internal const val MARKER = "#moodle-image-"
}
