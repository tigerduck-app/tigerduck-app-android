package org.ntust.app.tigerduck.network

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The one course-number rule, which the course-selection list, Moodle's course names and the share
 * codes read by: a course taken at NTU or NTNU, `3` and one letter, reaches the class table beside
 * NTUST's own (tigerduck-app-android#421, as iOS tigerduck-app#766).
 */
class CourseNoRuleTest {

    @Test
    fun `the list's course numbers are read, courses taken at NTU and NTNU too`() {
        val html = """
            <table>
            <tr><th>課程代碼</th><th>課程名稱</th></tr>
            <tr>
                <td>CS1010001</td><td>程式設計</td>
            </tr>
            <tr><td>3CS1010002</td><td>離散數學</td></tr>
            <tr><td>3N1010003</td><td>機器學習</td></tr>
            <tr><td>3T1010004</td><td>教育心理學</td></tr>
            <tr><td>A1010005</td><td>不是課號</td></tr>
            <tr><td>12</td><td>總學分</td></tr>
            </table>
        """.trimIndent()

        assertEquals(
            listOf("CS1010001", "3CS1010002", "3N1010003", "3T1010004"),
            CourseService.courseNosInListPage(html),
        )
    }

    /** The page goes on listing the course, with 二次退選 in its last cell, 備註. */
    @Test
    fun `a course withdrawn in the second drop period is left out, and only that one`() {
        val html = """
            <table>
            <tr><th>課程代碼</th><th>課程名稱</th><th>備註</th></tr>
            <tr><td>CS1010001</td><td>程式設計</td><td></td></tr>
            <tr>
                <td>CS1010002</td>
                <td>離散數學</td>
                <td><font color="red">
                    二次退選
                </font></td>
            </tr>
            <tr><td>CS1010003</td><td>機器學習</td><td>二次退選</td></tr>
            <tr><td>CS1010004</td><td>教育心理學</td><td>已選上</td></tr>
            </table>
        """.trimIndent()

        assertEquals(listOf("CS1010001", "CS1010004"), CourseService.courseNosInListPage(html))
    }

    @Test
    fun `a withdrawal's remark counts for its own row, closed or not, and the page's text for none`() {
        val unclosed = "<table><tr><td>CS1010001</td><td><tr><td>CS1010002</td><td>二次退選<tr><td>CS1010003</td><td></table>"
        val closed = "<table><tr><td>CS1010001</td><td></td></tr></table>"
        val note = "<p>二次退選期間請至系統辦理</p>"

        assertEquals(listOf("CS1010001", "CS1010003"), CourseService.courseNosInListPage(unclosed))
        assertEquals(listOf("CS1010001", "CS1010003"), CourseService.courseNosInListPage(unclosed + note))
        assertEquals(listOf("CS1010001"), CourseService.courseNosInListPage(note + closed + note))
    }

    @Test
    fun `a course number is a head of 3 and two letters, two letters, or 3 and one letter, then 6 or 7 letters or digits`() {
        val shapes = mapOf(
            "CS1010001" to true, "CS101001" to true, "3CS1010002" to true, "3N1010003" to true, "3T101004" to true,
            "3NG115701" to true, "N1010003" to false, "CS10100" to false, "3N10100030" to false, "cs1010001" to false,
            "CS1010-01" to false,
        )
        assertEquals(shapes, shapes.mapValues { (text, _) -> CourseService.isCourseNo(text) })
    }

    @Test
    fun `a Moodle course name drops a course number of another school`() {
        assertEquals("機器學習", MoodleService.courseName("115.1 3N1010003 機器學習"))
        assertEquals("程式設計", MoodleService.courseName("115.1 CS1010001 程式設計"))
        assertEquals("No code here", MoodleService.courseName("No code here"))
    }

    /** As tigerduck-app 532781f7 found Moodle naming some courses, with no space after the department. */
    @Test
    fun `a Moodle course name drops a course number its bracketed department runs into`() {
        assertEquals("程式語言", MoodleService.courseName("115.1【資工系】CS4001302 程式語言"))
    }

    /** iOS `AssignmentRoundCoursesTests.courseNameFromFullname`'s cases: the name is all that follows the number. */
    @Test
    fun `a Moodle course name keeps every word after the course number`() {
        assertEquals(
            "程式語言 Programming Languages",
            MoodleService.courseName("115.1【資工系】CS4001302 程式語言 Programming Languages"),
        )
        assertEquals("計算機概論", MoodleService.courseName("1151 CS1001301 計算機概論"))
        assertEquals("Programming Languages", MoodleService.courseName("Programming Languages"))
    }

    /** As iOS: the number is a whole word, or all after a department's `】`, never part of one. */
    @Test
    fun `a word that only holds a course number's shape is not the course number`() {
        assertEquals("Data Structures", MoodleService.courseName("1151 [ARCHITECTURE] CS1010001 Data Structures"))
        // Swift's split drops the empty piece after a closing 】.
        assertEquals("Data Structures", MoodleService.courseName("1151 【資工系】CS1010001】 Data Structures"))
    }

    @Test
    fun `a Moodle course name with nothing but spaces after the number is the fullname`() {
        assertEquals("1151 CS1010001 ", MoodleService.courseName("1151 CS1010001 "))
        assertEquals("Data", MoodleService.courseName("1151 CS1010001  Data "))
    }
}
