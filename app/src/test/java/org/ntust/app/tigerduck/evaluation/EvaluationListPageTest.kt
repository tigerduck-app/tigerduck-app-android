package org.ntust.app.tigerduck.evaluation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.evaluation.EvaluationFixtures.list
import org.ntust.app.tigerduck.evaluation.EvaluationFixtures.page

/** The term's list page read as the iPhone reads it (`CourseEvaluationPagesTests`). */
class EvaluationListPageTest {

    private val rules = BuiltInEvaluationRules.rules

    @Test
    fun `the list gives each course its section, state and opening`() {
        val list = list()
        assertEquals(EvaluationTerm.FINAL, list.term)
        assertEquals(9, list.courses.size)
        assertTrue(list.courses.all { it.section == EvaluationSection.GENERAL && !it.isDone && it.teacher == "教師" })
        val first = list.courses.first()
        assertEquals("CC9901101", first.courseNo)
        assertEquals("範例課程1", first.name)
        assertEquals(EvaluationCourse.Opening(subKind = "0", givelessonteach = "T002"), first.opening)
        assertEquals("REDACTED-1", list.token)
    }

    /** The school lists a course withdrawn in the second drop period unchecked, without a link, with a fixed note. */
    @Test
    fun `a withdrawn course is listed without a form, and a row missing only its link still fails`() {
        val page = page("CourseEvaluationList")
        val row = Regex("""<tr>\s*<td class="center">CC9901101</td>.*?</tr>""", RegexOption.DOT_MATCHES_ALL).find(page)!!
        val unlinked = row.value.replace(Regex("<a .*?</a>", RegexOption.DOT_MATCHES_ALL), "")
        val noted = unlinked.replaceFirst("<td class=\"center\"></td>", "<td class=\"center\">二次退選</td>")
        val list = EvaluationListPage.parse(page.replaceRange(row.range, noted), EvaluationTerm.FINAL)
        val course = list.courses.single { it.courseNo == "CC9901101" }
        assertTrue(course.isWithdrawn && !course.isPending && !course.isDone)
        assertEquals(8, list.courses.count { it.isPending })
        assertThrows(EvaluationPageChanged::class.java) {
            EvaluationListPage.parse(page.replaceRange(row.range, unlinked), EvaluationTerm.FINAL)
        }
        val otherNote = unlinked.replaceFirst("<td class=\"center\"></td>", "<td class=\"center\">停開</td>")
        assertThrows(EvaluationPageChanged::class.java) {
            EvaluationListPage.parse(page.replaceRange(row.range, otherNote), EvaluationTerm.FINAL)
        }
    }

    @Test
    fun `the English list reads the same`() {
        var page = page("CourseEvaluationList")
        val englishHeadings = listOf("General Course", "Speech&#160;Course", "Research Projects Course", "Extramural Internship Courses")
        rules.list.headings[0].zip(englishHeadings).forEach { (zh, en) -> page = page.replace("[$zh]", "[$en]") }
        rules.list.headers[0].zip(rules.list.headers[1]).filter { it.first.isNotEmpty() }
            .forEach { (zh, en) -> page = page.replace(">$zh</th>", ">$en</th>") }
        assertEquals(list().courses, EvaluationListPage.parse(page, EvaluationTerm.FINAL).courses)
    }

    @Test
    fun `the English list marks a withdrawn course by its Chinese note`() {
        val list = EvaluationListPage.parse(page("CourseEvaluationListWithdrawnEnglish"), EvaluationTerm.FINAL)
        val withdrawn = list.courses.single { it.courseNo == "CC9903101" }
        assertTrue(withdrawn.isWithdrawn && !withdrawn.isPending && withdrawn.opening == null)
        assertEquals(10, list.courses.size)
        assertEquals(9, list.courses.count { it.isPending })
    }

    @Test
    fun `every section is read in either language`() {
        val cases = mapOf(
            "CourseEvaluationListSections" to listOf(3, 0, 1, 1),
            "CourseEvaluationListSectionsEnglish" to listOf(3, 0, 1, 1),
            "CourseEvaluationListSpeech" to listOf(9, 2, 0, 0),
            "CourseEvaluationListSpeechEnglish" to listOf(9, 2, 0, 0),
        )
        for ((name, counts) in cases) {
            val list = EvaluationListPage.parse(page(name), EvaluationTerm.FINAL)
            assertEquals(name, counts, EvaluationSection.entries.map { section -> list.courses.count { it.section == section } })
            assertTrue(name, list.courses.all { it.isDone })
        }
    }

    @Test
    fun `a list that changed is refused`() {
        val page = page("CourseEvaluationList")
        val changes = listOf(
            "[一般課程]" to "[一般]",
            "<th style=\"width: 100px;\">授課教師</th>" to "<th style=\"width: 100px;\">老師</th>",
            "courseNo:'CC9901101'" to "courseNo:'CC9901102'",
            "JudgeQuestion/ListJudge',{courseNo:'CC9901101'" to "JudgeQuestion/ListMidJudge',{courseNo:'CC9901101'",
            "<td class=\"center\">CC9901101</td>" to "<td class=\"center\">CC990110</td>",
            "<td class=\"center\">3</td>" to "",
            "type=\"checkbox\" /></td>" to "type=\"checkbox\" /><span checked=\"checked\"></span></td>",
            "post('/JudgeCourseServ/JudgeQuestion/ListJudge',{courseNo:'CC9901101'" to
                "post( '/JudgeCourseServ/JudgeQuestion/ListJudge',{courseNo:'CC9901101'",
        )
        for ((old, new) in changes) {
            val changed = page.replace(old, new)
            assertNotEquals(old, page, changed)
            assertThrows(old, EvaluationPageChanged::class.java) { EvaluationListPage.parse(changed, EvaluationTerm.FINAL) }
        }
    }

    @Test
    fun `the done column reads attribute values as HTML does`() {
        val page = page("CourseEvaluationList")
        val changed = page.replace("type=\"checkbox\"", "type=\"CHECKBOX\"")
        assertNotEquals(page, changed)
        assertEquals(list().courses.map { it.isDone }, EvaluationListPage.parse(changed, EvaluationTerm.FINAL).courses.map { it.isDone })
    }

    @Test
    fun `a renamed section is read once the rules name it`() {
        val page = page("CourseEvaluationList").replace("[演講性質課程]", "[演講課程]")
        assertThrows(EvaluationPageChanged::class.java) { EvaluationListPage.parse(page, EvaluationTerm.FINAL) }
        val renamed = rules.copy(list = rules.list.copy(headings = listOf(listOf("一般課程", "演講課程", "實務專題課程", "校外實習課程"))))
        assertEquals(list().courses.size, EvaluationListPage.parse(page, EvaluationTerm.FINAL, renamed).courses.size)
    }

    @Test
    fun `a page the list's problems name in its report reads the headings it found`() {
        val error = assertThrows(EvaluationPageChanged::class.java) {
            EvaluationListPage.parse(page("CourseEvaluationList").replace("[一般課程]", "[一般]"), EvaluationTerm.FINAL)
        }
        assertEquals(listOf("sections [\"一般\", \"演講性質課程\", \"實務專題課程\", \"校外實習課程\"]"), error.problems)
        assertFalse(error.problems.isEmpty())
    }
}
