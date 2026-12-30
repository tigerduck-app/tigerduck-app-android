package org.ntust.app.tigerduck.network

import org.junit.Assert.assertEquals
import org.junit.Test
import org.ntust.app.tigerduck.network.model.CourseSearchResult

/**
 * The rooms in the timetable under course selection's list, and how they go ahead of the course
 * query's (tigerduck-app#1316, #1323). The pages and cases are iOS's.
 */
class CourseListTimetableTest {

    private fun timetable(cells: Map<String, String>): String {
        val rows = listOf("1", "2", "A").joinToString("\n") { period ->
            val slots = (1..7).joinToString("") { day -> "<td align=\"center\">${cells["$day-$period"].orEmpty()}</td>" }
            "<tr><td> $period </td><td>08:10～<br />09:00</td>$slots</tr>"
        }
        val days = "一二三四五六日".map { "<td>星期$it</td>" }.joinToString("")
        return "<table><tr><td>節次</td><td>時間</td>$days</tr>\n$rows\n</table>"
    }

    private fun cell(name: String, room: String, warning: String = "") =
        "$name<br>$room<br> <span style=\"background-color:Red;color:white\">$warning</span> <br> "

    @Test
    fun `the timetable gives a room for each period, none for a course without one, of a shared name or not listed`() {
        val html = """
            <table><tr><td>課碼</td><td>課程名稱</td></tr>
            <tr><td>CS1010001 </td><td> 程式設計 &amp; 實作</td></tr><tr><td>MA1010002</td><td>微積分</td></tr>
            <tr><td>PE1010003</td><td>排球</td></tr><tr><td>GE1010004</td><td>專題</td></tr><tr><td>GE1010005</td><td>專題</td></tr>
            </table>
        """.trimIndent() + timetable(
            mapOf(
                "1-1" to cell("程式設計 &amp; 實作", "TR-313"), "1-2" to cell("程式設計 &amp; 實作", "TR-313", "衝堂"),
                "3-A" to cell("程式設計 &amp; 實作", " TR-409-2 "), "2-1" to cell("微積分", "IB-101"),
                "2-2" to "微積分</br>IB-103<BR>", "4-1" to cell("排球", ""), "5-1" to cell("專題", "TR-101"),
                "5-2" to cell("別的課", "TR-102"),
                "7-2" to cell("微積分", "IB-102") + cell("程式設計 &amp; 實作", "TR-314"),
            ),
        )

        val listed = CourseListRows.read(html)

        assertEquals(
            mapOf(
                "CS1010001" to mapOf("1-1" to "TR-313", "1-2" to "TR-313", "3-A" to "TR-409-2", "7-2" to "TR-314"),
                "MA1010002" to mapOf("2-1" to "IB-101", "2-2" to "IB-103", "7-2" to "IB-102"),
            ),
            listed.rooms,
        )
        assertEquals(5, listed.enrolled.size)
    }

    private fun row(node: String, room: String? = "TR-313") = CourseSearchResult(
        semester = "1152", courseNo = NO, courseName = "Deep Learning", courseTeacher = "Wang",
        dimension = null, creditPoint = "3", requireOption = null, allYear = null, chooseStudent = null,
        restrict1 = null, restrict2 = null, courseTimes = null, practicalTimes = null, classRoomNo = room,
        node = node, contents = null,
    )

    private fun course(listed: ListedRooms, vararg rows: CourseSearchResult) =
        CourseService.courseFrom(listed.over(rows.toList(), NO), moodle = null)

    @Test
    fun `the list's rooms go first, and the course query fills the periods it has none for`() {
        val listed = ListedRooms(mapOf(NO to mapOf("1-3" to "IB-609", "1-4" to "IB-609, IB-609", "2-1" to "IB-1")), isFresh = true)

        val course = course(listed, row("M3,M4"), row("R6"))

        assertEquals(mapOf("1-3" to "IB-609", "1-4" to "IB-609", "4-6" to "TR-313"), course.classroomMap)
        assertEquals("IB-609, TR-313", course.classroom)
        assertEquals(mapOf(1 to listOf("3", "4"), 4 to listOf("6")), course.schedule)
    }

    @Test
    fun `a room of an old list gives way to the one the course query names, and fills one it does not`() {
        val listed = ListedRooms(mapOf(NO to mapOf("1-3" to "IB-609", "4-6" to "IB-101")), isFresh = false)

        assertEquals(mapOf("1-3" to "TR-313", "4-6" to "IB-101"), course(listed, row("M3"), row("R6", room = null)).classroomMap)
        assertEquals(mapOf("1-3" to "IB-609"), course(listed, row("M3", room = " ")).classroomMap)
    }

    @Test
    fun `another course's rooms change nothing, and a listed room is shown as the query's are`() {
        val rows = listOf(row("M3"))
        assertEquals(rows, ListedRooms(mapOf("CS1001301" to mapOf("1-3" to "IB-609")), isFresh = true).over(rows, NO))
        val shown = ListedRooms(mapOf(NO to mapOf("1-3" to "國際大樓")), isFresh = true).over(rows, NO) { "IB" }
        assertEquals(listOf("IB"), shown.map { it.classRoomNo })
    }

    private companion object {
        const val NO = "AI6002301"
    }
}
