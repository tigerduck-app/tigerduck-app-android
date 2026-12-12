package org.ntust.app.tigerduck.ui.screen.classtable.sharing

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Share class table, the scanner's Share included, passes on the user's own class table whoever's
 * is on screen (#913): a pen pal's or an imported class table is never passed on. The share code is
 * built from the user's own student ID and own courses ([ClassTableViewModel.refreshShareTerms]
 * reads the user's list, never the table on screen), and the scanner's Share is the same own share.
 * The pairing code is the account's own. The class table view model takes a screen's worth of
 * collaborators, so this reads the wiring.
 */
class ShareOwnTableWiringTest {

    private fun source(rel: String): String {
        val path = "src/main/java/org/ntust/app/tigerduck/$rel"
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            File(dir, path).let { if (it.isFile) return it.readText() }
            File(dir, "app/$path").let { if (it.isFile) return it.readText() }
            dir = dir.parentFile
        }
        throw AssertionError("Could not locate $rel from ${File("").absolutePath}")
    }

    /**
     * [name]'s body, its first declaration's, without comments: up to the next line at its indent
     * that isn't its closing brace, or the enclosing class's closing brace.
     */
    private fun body(rel: String, name: String): String {
        val lines = source(rel).lines()
        val start = lines.indexOfFirst { Regex("""\bfun $name\(""").containsMatchIn(it) }
        assertTrue("$rel no longer declares $name", start >= 0)
        val indent = lines[start].takeWhile { it == ' ' }.length
        val end = (start + 1 until lines.size).firstOrNull { i ->
            val line = lines[i]
            val at = line.takeWhile { it == ' ' }.length
            line.isNotBlank() && (at < indent || (at == indent && !line.trimStart().startsWith("}")))
        } ?: lines.size
        return lines.subList(start, end).joinToString("\n")
            .replace(Regex("""/\*[\s\S]*?\*/"""), "")
            .replace(Regex("""(?<!:)//.*"""), "")
    }

    /** What someone else's class table is read from: the table on screen, or the store of imported ones. */
    private val othersTable = listOf(
        "shownTable", "shownPerson", "importedTables", "displayed", "drawnTables", "importedClassTableStore",
    )

    @Test
    fun `the share code's terms are read from the user's own courses, never the table on screen`() {
        val read = body("ui/screen/classtable/ClassTableViewModel.kt", "refreshShareTerms")
        assertTrue("refreshShareTerms no longer reads the user's own list", "_courses.value" in read)
        assertTrue("refreshShareTerms no longer reads the user's other terms from the cache", "dataCache.loadCourses(semester)" in read)
        for (name in othersTable) assertFalse("refreshShareTerms reads $name, someone else's table", name in read)
    }

    @Test
    fun `the share code and the scanner's Share name the user, whoever's class table is shown`() {
        val sheets = "ui/navigation/ClassTableOverlays.kt"
        val export = body(sheets, "export")
        assertTrue("the share code no longer names the user's own student ID", "classTable.studentId" in export)
        assertTrue("the share code no longer carries the user's own terms", "classTable.shareTerms.value" in export)
        assertTrue("the scanner's Share is no longer the user's own share", "ownShare(" in body(sheets, "scannerShare"))
        for (fn in listOf("export", "shareAction", "ownShare", "scannerShare")) {
            val code = body(sheets, fn)
            for (name in othersTable) assertFalse("$fn reads $name, someone else's table", name in code)
        }
    }
}
