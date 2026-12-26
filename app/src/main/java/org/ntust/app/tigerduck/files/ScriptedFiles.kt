package org.ntust.app.tigerduck.files

/**
 * The web pages and SVGs, by name or by type, which a viewer may run scripts in: one list for
 * downloads, Moodle's files and mail attachments. The same as iOS `ScriptedPreview`.
 */
object ScriptedFiles {
    /** A web page's extensions. */
    val PAGE_EXTENSIONS = setOf(
        "html", "htm", "shtml", "shtm", "xhtml", "xhtm", "xht", "mht", "mhtml", "webarchive",
    )

    val EXTENSIONS = PAGE_EXTENSIONS + setOf("svg", "svgz")

    private val CONTENT_TYPES = setOf(
        "text/html", "application/xhtml+xml", "multipart/related", "application/x-mimearchive", "application/x-webarchive",
        "image/svg+xml",
    )

    /** Whether [mimeType], its parameters aside, in any case, is one of theirs. */
    fun isScriptedType(mimeType: String): Boolean = mimeType.substringBefore(';').trim().lowercase() in CONTENT_TYPES
}
