package org.ntust.app.tigerduck.network

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * A course withdrawn from in the second round (二次退選) stays on the 選課清單 page with a note, and is
 * no course of the term. The rows are the page's six cells, the last the 備註; made-up courses.
 */
class CourseListRowsTest {

    /** The site's menu, whose words are on every page. */
    private val menu = """<ul><li> <a Style="font-size:18px;" href="/Withdraw/W01">二次退選</a></li></ul>"""

    private fun row(no: String, note: String, name: String = "課程") =
        "<tr><td>$no </td><td>$name</td><td>3</td><td><span>必修</span></td><td>教師</td><td>$note</td></tr>"

    private fun page(vararg rows: String) =
        "<html><body>$menu<table><tr><th>課程代碼</th><th>備註</th></tr>${rows.joinToString("\n")}</table>$menu</body></html>"

    private fun listed(vararg rows: String) = CourseService.courseNosInListPage(page(*rows)).enrolled

    @Test
    fun `a row that says it was withdrawn from is no course, and the menu's words take none off`() {
        assertEquals(listOf("CS1010001", "CS1010003"), listed(row("CS1010001", ""), row("CS1010002", "二次退選"), row("CS1010003", "加選")))
    }

    @Test
    fun `the note is read however it is written`() {
        for (note in listOf(
            "<span class=\"red\">二次退選</span>", " 二次 退選 ", "\n  二次\n  退選\n", "二次&nbsp;退選", "二次　退選",
            "&#20108;次退選", "二次<br/>退選", "<b>二次</b><b>退選</b>",
        )) {
            assertEquals(note, listOf("CS1010001"), listed(row("CS1010002", note), row("CS1010001", "")))
        }
    }

    @Test
    fun `a cell that only mentions it, or offers it, takes no course off`() {
        for (note in listOf(
            "本課程不得二次退選", "已二次退選(12/01)", "二次退選截止", "退選", "二次",
            "<button type=\"button\">二次退選</button>", "<a href=\"/Withdraw/W01\">二次退選</a>",
            "<input type=\"submit\" value=\"二次退選\">", "<input type=\"checkbox\">二次退選",
            "<A HREF=\"/TwoSub/E01\">二次退選</A>",
        )) {
            assertEquals(note, listOf("CS1010002"), listed(row("CS1010002", note)))
        }
    }

    @Test
    fun `words outside the row's own text do not count`() {
        for (note in listOf("<!-- 二次退選 -->", "<span title=\"二次退選\"></span>")) {
            assertEquals(note, listOf("CS1010002"), listed(row("CS1010002", note)))
        }
        // A commented-out row is not on the page.
        assertEquals(listOf("CS1010001"), listed("<!-- ${row("CS1010002", "")} -->", row("CS1010001", "")))
        // Not joined across two cells.
        assertEquals(listOf("CS1010002"), listed("<tr><td>CS1010002</td><td>二次</td><td>退選</td></tr>"))
    }

    @Test
    fun `a row never closed ends at the next row or the table`() {
        val open = "<tr><td>CS1010001</td><td>課程</td>"
        assertEquals(listOf("CS1010001"), listed(open, row("CS1010002", "二次退選")))
        assertEquals(listOf("CS1010001"), listed(open))
    }

    @Test
    fun `withdrawn courses are told apart from the enrolled, with no course enrolled too`() {
        fun read(html: String) = CourseService.courseNosInListPage(html).let { it.enrolled to it.withdrawn }

        assertEquals(listOf("CS1010001") to setOf("CS1010002"), read(page(row("CS1010001", ""), row("CS1010002", "二次退選"))))
        assertEquals(
            emptyList<String>() to setOf("CS1010001", "CS1010002"),
            read(page(row("CS1010001", "二次退選"), row("CS1010002", "二次退選"), row("", "二次退選"))),
        )
        assertEquals(emptyList<String>() to emptySet<String>(), read(menu))
    }
}

/** A cell with the words that is not the note is told to the log, for a note the school words otherwise, and nothing of the row with it. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class CourseListRowsLogTest {

    private fun logged(vararg cells: String): List<String> {
        ShadowLog.clear()
        CourseListRows.read(cells.joinToString("") { "<tr><td>CS1010001</td><td>Course</td><td>$it</td></tr>" })
        return ShadowLog.getLogs().map { it.msg }.filter { "二次退選" in it }
    }

    @Test
    fun `cells that mention the note without being it make one line, with no course in it`() {
        val line = "2 cells of the course list mention 二次退選 but are not the note, 1 of them with a control"
        assertEquals(listOf(line), logged("二次退選 12/01", "<a href=\"/x\">二次退選</a>", "二次退選", ""))
    }

    @Test
    fun `the note itself, or no mention of it, makes none`() {
        assertEquals(emptyList<String>(), logged("<b>二次退選</b>", "", "加選"))
    }
}
