package org.ntust.app.tigerduck.browser

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Writes the browser's page scripts that change how a page's own scripts behave, and find in page's,
 * to `build/page-scripts`, where `tools/page-scripts/empty-window.test.cjs` and `find.test.cjs` run
 * them in jsdom: the JVM has no JavaScript to run them in.
 */
class PageScriptsExport {

    @Test
    fun `writes the empty window's and find's scripts for the jsdom runs`() {
        val out = File("build/page-scripts").apply {
            deleteRecursively()
            mkdirs()
        }
        File(out, "empty-window.js").writeText(BrowserPageScripts.EMPTY_WINDOW)
        // As BrowserFind calls it, with its arguments named the same.
        File(out, "find.js").writeText("function tigerduckFind(action, ranges, index, budget, dark) {\n${BrowserFindScript.SOURCE}\n}\n")

        assertTrue(File(out, "empty-window.js").length() > 0)
        assertTrue(File(out, "find.js").length() > 0)
    }
}
