package org.ntust.app.tigerduck.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.mail.warning.MailWarnings
import org.ntust.app.tigerduck.mail.warning.RiskReason
import org.ntust.app.tigerduck.network.model.moodle.MoodleFile
import org.ntust.app.tigerduck.network.moodle.isWebPage

/** One list of web pages and SVGs for every place that keeps them out of a viewer, iOS `ScriptedPreview`'s. */
class ScriptedFilesTest {

    @Test
    fun `the extensions are the iPhone's`() {
        assertEquals(
            setOf("html", "htm", "shtml", "shtm", "xhtml", "xhtm", "xht", "mht", "mhtml", "webarchive", "svg", "svgz"),
            ScriptedFiles.EXTENSIONS,
        )
    }

    @Test
    fun `every one is shared, not viewed, and asked about in mail`() {
        for (extension in ScriptedFiles.EXTENSIONS) {
            for (type in listOf("application/octet-stream", "image/png", "text/plain")) {
                assertEquals(extension, FileOpening.ShareOnly, FileViewing.opening(type, "page.${extension.uppercase()}"))
            }
            assertEquals(extension, RiskReason.RISKY_TYPE, MailWarnings.riskReason("page.$extension", "application/octet-stream", ""))
            assertEquals(extension, RiskReason.DOUBLE_EXTENSION, MailWarnings.riskReason("page.pdf.$extension", "", ""))
        }
    }

    @Test
    fun `their types are too, whatever the name, in any case and with parameters`() {
        for (type in listOf(
            "text/html", "application/xhtml+xml", "multipart/related", "application/x-mimearchive", "application/x-webarchive",
            "image/svg+xml",
        )) {
            assertTrue(type, ScriptedFiles.isScriptedType("${type.uppercase()}; charset=utf-8"))
            assertEquals(type, FileOpening.ShareOnly, FileViewing.opening("$type; charset=utf-8", "notes.pdf"))
        }
        for (type in listOf("", "text/plain", "image/png", "application/pdf")) assertFalse(type, ScriptedFiles.isScriptedType(type))
    }

    @Test
    fun `a page is a web page by its name, an SVG is not`() {
        fun file(name: String) = MoodleFile(name, 1, "", null, null, "/")
        for (extension in ScriptedFiles.PAGE_EXTENSIONS) assertTrue(extension, file("a.$extension").isWebPage())
        for (name in listOf("a.svg", "a.svgz", "a.pdf", "html")) assertFalse(name, file(name).isWebPage())
    }
}
