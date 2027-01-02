package org.ntust.app.tigerduck.data.moodle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.data.model.AssignmentStatus
import org.ntust.app.tigerduck.network.model.moodle.MoodleAssignmentRecord
import org.ntust.app.tigerduck.network.model.moodle.MoodleCourseGrades
import org.ntust.app.tigerduck.network.model.moodle.MoodleCourseSummary
import org.ntust.app.tigerduck.network.model.moodle.MoodleDiscussionList
import org.ntust.app.tigerduck.network.model.moodle.MoodleGradeItem
import org.ntust.app.tigerduck.network.model.moodle.MoodleMember
import org.ntust.app.tigerduck.network.model.moodle.MoodleMemberList
import org.ntust.app.tigerduck.network.model.moodle.MoodleMemberRole
import org.ntust.app.tigerduck.network.model.moodle.MoodleTermForums
import java.util.Date
import java.util.Locale

class MoodleLogicTest {

    private fun grade(id: Int, type: String = "mod", grade: String? = "90", hidden: Boolean = false, max: Double? = 100.0) =
        MoodleGradeItem(id, "Item $id", type, "assign", 30 + id, grade, max, hidden, "")

    private fun member(id: Int, fullName: String, vararg roles: String, idNumber: String? = null) = MoodleMember(
        id = id, fullName = fullName, idNumber = idNumber, email = null,
        groups = emptyList(), roles = roles.map { MoodleMemberRole(it, "", 0) }, pictureUrl = null,
        description = "", interests = emptyList(), fields = emptyList(),
    )

    @Test
    fun `a section row shows only for a kind with something in it`() {
        val term = MoodleTermForums(
            listOf(5, 6),
            listOf(
                testForum(id = 1, courseId = 5, type = "news", count = 3, unread = 2),
                testForum(id = 2, courseId = 6, type = "news", count = 9, unread = 0),
            ),
        )
        val grades = MoodleCourseGrades(listOf(grade(1), grade(2, grade = null), grade(3, type = "course")))
        val onlyMe = MoodleMemberList(ownId = 1, members = listOf(member(1, "Me")))

        val rows = MoodleSections.rows(term, courseId = 5, grades = grades, members = onlyMe)

        assertEquals(
            listOf(
                MoodleSectionRow(MoodleSectionRow.Kind.ANNOUNCEMENTS, 3, hasUnread = true),
                MoodleSectionRow(MoodleSectionRow.Kind.GRADES, 2, hasUnread = false),
            ),
            rows,
        )
        assertTrue("a term copy that does not cover the course shows nothing",
            MoodleSections.rows(term, courseId = 7, grades = null, members = null).isEmpty())
    }

    @Test
    fun `the grades row counts what is not graded yet too, and a total alone keeps it`() {
        val ungraded = MoodleCourseGrades(listOf(grade(1), grade(2, grade = null), grade(4, hidden = true), grade(5, type = "category")))
        assertEquals(3, MoodleSections.rows(null, 5, ungraded, null).single().count)
        assertEquals(listOf(1, 2, 4), MoodleGrades.listed(ungraded).map { it.id })

        val onlyTotal = MoodleCourseGrades(listOf(grade(3, type = "course")))

        assertEquals(
            MoodleSectionRow(MoodleSectionRow.Kind.GRADES, 0, false),
            MoodleSections.rows(null, 5, onlyTotal, null).single(),
        )
        assertTrue(
            "nothing shown, total included, has no row",
            MoodleSections.rows(null, 5, MoodleCourseGrades(listOf(grade(3, grade = null, type = "course"))), null).isEmpty(),
        )
    }

    @Test
    fun `the members row needs someone besides the account`() {
        val list = MoodleMemberList(ownId = 1, members = listOf(member(1, "Me"), member(2, "You")))
        val rows = MoodleSections.rows(null, 5, null, list)
        assertEquals(MoodleSectionRow(MoodleSectionRow.Kind.MEMBERS, 2, false), rows.single())
    }

    @Test
    fun `a summary that only repeats the course's names or codes is not shown`() {
        val names = listOf("資料結構 Data Structures")
        assertFalse(MoodleSections.isWorthShowing(MoodleCourseSummary("", "1151CS3005301", emptyList(), null, null), listOf("1151CS3005301")))
        assertFalse(MoodleSections.isWorthShowing(MoodleCourseSummary("", "資料結構  data structures", names, null, null), emptyList()))
        assertFalse("digits only", MoodleSections.isWorthShowing(MoodleCourseSummary("", "2026", emptyList(), null, null), emptyList()))
        assertTrue(MoodleSections.isWorthShowing(MoodleCourseSummary("", "Weekly quizzes", names, null, null), listOf("CS3005301")))
    }

    @Test
    fun `discussions sort pinned first, then newest`() {
        val list = MoodleDiscussionList(
            1,
            listOf(
                testDiscussion(1, created = 100),
                testDiscussion(2, created = 300),
                testDiscussion(3, created = 50, pinned = true),
            ),
            pageCount = 1, hasMore = false,
        )
        assertEquals(listOf(3, 2, 1), MoodleDiscussions.sorted(list).map { it.id })
    }

    @Test
    fun `a full page means there may be more, and a repeat is not listed twice`() {
        val first = MoodleDiscussions.append(MoodleDiscussions.empty(1), (1..20).map { testDiscussion(it) })
        assertTrue(first.hasMore)
        assertEquals(1, first.pageCount)
        val second = MoodleDiscussions.append(first, listOf(testDiscussion(20), testDiscussion(21)))
        assertFalse(second.hasMore)
        assertEquals(21, second.discussions.size)
    }

    @Test
    fun `members group by role, staff by name and students by ID`() {
        val members = listOf(
            member(1, "B2 @ Zed", "student", idNumber = "B2"),
            member(2, "B1 @ Amy", "student", idNumber = "B1"),
            member(3, "Ng", "editingteacher"),
            member(4, "Lee", "teacher"),
            member(5, "Ann", "editingteacher", "student"),
            member(6, "Odd", "observer"),
            member(7, "No role"),
        )
        val sections = MoodleMembers.sections(members, locale = Locale.ENGLISH)

        assertEquals(
            listOf(
                MoodleMemberPlacement.Instructors,
                MoodleMemberPlacement.Assistants,
                MoodleMemberPlacement.Other(0, "observer"),
                MoodleMemberPlacement.Students,
            ),
            sections.map { it.placement },
        )
        assertEquals("a teacher who is also a student shows once, as a teacher",
            listOf(5, 3), sections[0].members.map { it.id })
        assertEquals("students by ID, one without after", listOf(2, 1, 7), sections[3].members.map { it.id })
    }

    @Test
    fun `lowercase Moodle idnumber normalizes to uppercase for display and student ID sorting`() {
        val me = member(1, "B11215002 @ Me", "student", idNumber = "b11215002")
        val earlier = member(2, "B11215001 @ Earlier", "student")
        val later = member(3, "m11215003 @ Later", "student")
        val blankIdNumber = member(4, "b11215004 @ Blank", "student", idNumber = "   ")

        assertEquals("B11215002", me.studentId)
        assertEquals("M11215003", later.studentId)
        assertEquals("B11215004", blankIdNumber.studentId)

        val sections = MoodleMembers.sections(listOf(later, blankIdNumber, me, earlier), locale = Locale.ENGLISH)
        assertEquals(
            "lowercase idnumber must sort with B-prefix IDs, not after M",
            listOf(2, 1, 4, 3),
            sections.single().members.map { it.id },
        )
    }

    // The pin-myself list of tigerduck-app#1032: two teachers, and the account (42) among three students.
    private val pinList = listOf(
        member(5, "Zed Teacher", "editingteacher"),
        member(6, "Amy Teacher", "editingteacher"),
        member(43, "B11399001 @ Duck One", "student", idNumber = "B11399001"),
        member(42, "B11399005 @ Tiger Duck", "student", idNumber = "B11399005"),
        member(44, "B11399009 @ Duck Nine", "student", idNumber = "B11399009"),
    )

    private fun pinnedIds(query: String = "", pinned: Int?, members: List<MoodleMember> = pinList) =
        MoodleMembers.sections(members, query, Locale.ENGLISH, pinned = pinned).map { section -> section.members.map { it.id } }

    @Test
    fun `pinned, the account's own row comes first in its section and only there`() {
        assertEquals(listOf(listOf(6, 5), listOf(42, 43, 44)), pinnedIds(pinned = 42))
        assertEquals(listOf(listOf(6, 5), listOf(43, 42, 44)), pinnedIds(pinned = null))
    }

    @Test
    fun `a search keeps the account's row first while it matches`() {
        assertEquals(listOf(listOf(42, 43, 44)), pinnedIds("duck", pinned = 42))
        assertEquals(listOf(listOf(43, 42, 44)), pinnedIds("duck", pinned = null))
        assertEquals(listOf(listOf(44)), pinnedIds("nine", pinned = 42))
    }

    @Test
    fun `an own id not on the list moves nothing`() {
        assertEquals(listOf(listOf(6, 5), listOf(43, 42, 44)), pinnedIds(pinned = 99))
    }

    @Test
    fun `an account listed with the assistants comes first among them`() {
        val members = pinList.map { if (it.id == 42) member(42, "Tiger Duck", "teacher") else it } + member(7, "Amy Assistant", "teacher")

        assertEquals(listOf(listOf(6, 5), listOf(42, 7), listOf(43, 44)), pinnedIds(pinned = 42, members = members))
        assertEquals(listOf(listOf(6, 5), listOf(7, 42), listOf(43, 44)), pinnedIds(pinned = null, members = members))
    }

    @Test
    fun `the search matches name, student ID or the department name the row shows`() {
        val members = listOf(
            member(1, "B00015001 @ Amy", "student"),
            // Moodle's own field: the degree level, which the row no longer shows.
            member(2, "B00000002 @ Bob", "student"),
        )
        val names = mapOf("cs" to "Computer Science and Information Engineering")
        fun found(query: String) = MoodleMembers.sections(members, query, department = { names[it.departmentKey] }).flatMap { it.members }.map { it.id }

        assertEquals(listOf(2), found("bob"))
        assertEquals(listOf(1), found("15001"))
        assertEquals("the name shown beside the ID", listOf(1), found("computer science"))
        assertTrue(found("zzz").isEmpty())
    }

    @Test
    fun `a bachelor's, master's or doctoral student ID names the department its code stands for`() {
        assertEquals("15", MoodleDepartment.code("B00015999"))
        assertEquals("cs", MoodleDepartment.key("B00015999"))
        // The codes of the school's course department code table (tigerduck-app#1030).
        val keys = mapOf(
            "01" to "im", "02" to "et", "03" to "me", "04" to "tx", "05" to "ct", "06" to "ch", "07" to "ee",
            "08" to "ba", "09" to "mi", "10" to "dt", "11" to "ve", "12" to "ac", "13" to "ad", "15" to "cs",
            "16" to "mg", "17" to "fl", "18" to "fn", "19" to "eo", "20" to "tm", "21" to "ma", "22" to "en",
            "23" to "be", "24" to "pa", "25" to "ci", "27" to "ic", "30" to "hc", "31" to "ce", "32" to "ec",
            "33" to "mb", "37" to "gd", "51" to "si", "52" to "ai", "53" to "es", "54" to "as",
        )
        for ((code, key) in keys) {
            for (letter in listOf("B", "b", "M", "m", "D", "d")) {
                assertEquals("$letter$code", key, MoodleDepartment.key("${letter}199${code}042"))
            }
        }
        assertEquals(keys.values.toSet(), MoodleDepartment.keys)
    }

    @Test
    fun `another letter's ID has no department code`() {
        for (id in listOf("T00015999", "A19915042")) {
            assertNull(id, MoodleDepartment.code(id))
            assertNull(id, MoodleDepartment.key(id))
        }
        assertNull(MoodleDepartment.key(null))
        assertNull(MoodleDepartment.key(""))
        assertNull("too short to carry a code", MoodleDepartment.key("B000"))
    }

    @Test
    fun `a code the app has no name for shows no department`() {
        assertEquals("99", MoodleDepartment.code("B19999042"))
        // 34 and 35 are left out on purpose, the list and real IDs disagree; 14 and 41 to 45 are discontinued.
        for (id in listOf("B19999042", "M19926042", "B19934042", "M19935042", "D19914042", "B19941042", "D19945042")) {
            assertNull(id, MoodleDepartment.key(id))
        }
    }

    @Test
    fun `an ID that is not a letter and eight digits has no department, whatever its 5th and 6th characters`() {
        // Cut short at 6, 7 and 8 characters, or one too long, each with a confirmed code in place.
        for (id in listOf("B00015", "B000159", "B0001599", "B000159999")) {
            assertNull(id, MoodleDepartment.code(id))
            assertNull(id, MoodleDepartment.key(id))
        }
        // Nine characters, but not digits after the B: letters, a space, or another script's digits.
        for (id in listOf("B000AB999", "BX0015999", "B0001599X", "B000 5999", "B000１５999")) {
            assertNull(id, MoodleDepartment.code(id))
            assertNull(id, MoodleDepartment.key(id))
        }
    }

    @Test
    fun `names read from NTUST's ID @ name form`() {
        assertEquals("Amy", MoodlePersonName.displayName("B00000001 @ Amy"))
        assertEquals("B00000001", MoodlePersonName.studentId("B00000001 @ Amy"))
        assertEquals("Teacher Wang", MoodlePersonName.displayName("Teacher Wang"))
        assertNull(MoodlePersonName.studentId("Teacher Wang"))
    }

    @Test
    fun `a full name in either spelling gives the name and the student ID`() {
        // As the iPhone's MoodlePersonNameTests: "ID @ name", or "name ID@" in some users' order.
        val cases = listOf(
            Triple("B00015999 @ Tiger Duck", "Tiger Duck", "B00015999"),
            Triple("B00015999@塔克", "塔克", "B00015999"),
            Triple("Tiger Duck B00015999@", "Tiger Duck", "B00015999"),
            Triple(" 塔克  B00015999@ ", "塔克", "B00015999"),
            Triple("B00015999@", "B00015999@", "B00015999"),
            Triple("Tiger Duck@", "Tiger Duck@", "Tiger Duck"),
            Triple("@ Tiger Duck", "Tiger Duck", null),
            Triple("Tiger Duck", "Tiger Duck", null),
        )
        for ((fullName, name, studentId) in cases) {
            assertEquals(fullName, name, MoodlePersonName.displayName(fullName))
            assertEquals(fullName, studentId, MoodlePersonName.studentId(fullName))
        }
    }

    @Test
    fun `a number grade reads without the zeros ending its decimals, anything else stays whole`() {
        assertEquals("85", MoodleGrades.shownGrade(grade(1, grade = "85.00")))
        assertEquals("85.5", MoodleGrades.shownGrade(grade(1, grade = "85.50")))
        assertEquals("85,5", MoodleGrades.shownGrade(grade(1, grade = "85,50")))
        assertEquals("0", MoodleGrades.shownGrade(grade(1, grade = "0.00")))
        assertEquals("-3", MoodleGrades.shownGrade(grade(1, grade = "-3.0")))
        // A whole number's own zeros are its digits.
        assertEquals("100", MoodleGrades.shownGrade(grade(1, grade = "100")))
        assertEquals("A+", MoodleGrades.shownGrade(grade(1, grade = "A+")))
        assertEquals("95.00 %", MoodleGrades.shownGrade(grade(1, grade = "95.00 %")))
        assertNull(MoodleGrades.shownGrade(grade(1, grade = null)))
    }

    @Test
    fun `the maximum shows only beside a number`() {
        assertEquals("100", MoodleGrades.maxText(grade(1, grade = "95.00")))
        assertEquals("12.5", MoodleGrades.maxText(grade(1, grade = "10", max = 12.5)))
        assertNull(MoodleGrades.maxText(grade(1, grade = "A+")))
        assertNull(MoodleGrades.maxText(grade(1, grade = "95 %")))
    }

    @Test
    fun `an item from an activity opens it, a manual one has nothing to open`() {
        assertEquals("/mod/assign/view.php?id=31", MoodleGrades.activityPath(grade(1)))
        assertNull(MoodleGrades.activityPath(grade(1).copy(module = null)))
        assertNull(MoodleGrades.activityPath(grade(1).copy(module = "../x")))
    }

    @Test
    fun `groups are listed with the language's own separator`() {
        assertEquals("A 組、B 組", MoodleMembers.groupsText(listOf("A 組", "B 組"), Locale.TRADITIONAL_CHINESE))
        assertEquals("Team A, Team B", MoodleMembers.groupsText(listOf("Team A", "Team B"), Locale.ENGLISH))
    }

    private fun record(id: Int, courseId: Int = 5, due: Long = 0, noSubmissions: Boolean = false) = MoodleAssignmentRecord(
        assignId = id, cmid = id * 10, courseId = courseId, name = "A$id", dueDate = due, cutoffDate = 0,
        allowSubmissionsFrom = 0, intro = "", introAttachments = emptyList(), noSubmissions = noSubmissions,
        teamSubmission = false,
    )

    private fun listed(id: Int, dueMs: Long, completed: Boolean = false, submittedAtMs: Long? = null, cutoffMs: Long? = null) = Assignment(
        assignmentId = id.toString(), courseNo = "CS3005301", courseName = "DS", title = "A$id", dueDate = Date(dueMs),
        isCompleted = completed, moodleUrl = "https://moodle2.ntust.edu.tw/mod/assign/view.php?id=${id * 10}",
        cutoffDate = cutoffMs?.let(::Date), submittedAt = submittedAtMs?.let(::Date),
    )

    @Test
    fun `the assignments row counts every assignment of the course, after the materials, before the grades`() {
        val term = MoodleTermForums(listOf(5), listOf(testForum(id = 1, courseId = 5, type = "news", count = 3)))
        val grades = MoodleCourseGrades(listOf(grade(1)))

        val rows = MoodleSections.rows(term, courseId = 5, grades = grades, members = null, materials = testMaterials(), assignmentCount = 4)

        assertEquals(
            listOf(MoodleSectionRow.Kind.ANNOUNCEMENTS, MoodleSectionRow.Kind.MATERIALS, MoodleSectionRow.Kind.ASSIGNMENTS, MoodleSectionRow.Kind.GRADES),
            rows.map { it.kind },
        )
        assertEquals(MoodleSectionRow(MoodleSectionRow.Kind.ASSIGNMENTS, 4, hasUnread = false), rows[2])
        assertTrue("a course with no assignments has no row",
            MoodleSections.rows(null, 5, null, null, assignmentCount = 0).isEmpty())
    }

    @Test
    fun `an entry pairs the record with Home's row, and a row no round recorded gets a record from the row`() {
        val records = listOf(record(701, due = 1_790_600_000L), record(702))
        val rows = listOf(listed(701, dueMs = 1_790_600_000_000L), listed(703, dueMs = 1_790_700_000_000L, cutoffMs = 1_790_800_000_000L))

        val recorded = MoodleAssignmentEntries.of("701", records, rows)!!
        assertEquals(records[0], recorded.record)
        assertEquals(rows[0], recorded.listed)

        val unlisted = MoodleAssignmentEntries.of("702", records, rows)!!
        assertEquals(records[1], unlisted.record)
        assertNull("Home leaves out an undated assignment", unlisted.listed)

        val fromRow = MoodleAssignmentEntries.of("703", records, rows)!!
        assertEquals(rows[1], fromRow.listed)
        assertEquals(703, fromRow.record.assignId)
        assertEquals("the course module comes from the row's Moodle link", 7030, fromRow.record.cmid)
        assertEquals(0, fromRow.record.courseId)
        assertEquals("A703", fromRow.record.name)
        assertEquals(1_790_700_000L, fromRow.record.dueDate)
        assertEquals(1_790_800_000L, fromRow.record.cutoffDate)
        assertEquals("", fromRow.record.intro)
        assertFalse(fromRow.record.noSubmissions)

        assertNull("an id in neither is not this account's homework", MoodleAssignmentEntries.of("999", records, rows))
    }

    @Test
    fun `an undated assignment is due on the extension Home's row knows of, else never`() {
        val undated = listed(7, dueMs = 0).copy(dueDate = null)
        assertEquals(0L, MoodleAssignmentEntry(record(7), undated).studentDueSeconds)
        val extended = undated.copy(extensionDueDate = Date(1_790_600_000_000L))
        assertEquals(1_790_600_000L, MoodleAssignmentEntry(record(7), extended).studentDueSeconds)
        assertEquals(
            "a row no round recorded gets a record with no due date",
            0L,
            MoodleAssignmentEntries.of("7", emptyList(), listOf(undated))?.record?.dueDate,
        )
    }

    @Test
    fun `the course module is read from an assignment's Moodle link only`() {
        assertEquals(9101, MoodleAssignmentEntries.cmidOf("https://moodle2.ntust.edu.tw/mod/assign/view.php?id=9101"))
        assertNull(MoodleAssignmentEntries.cmidOf("https://moodle2.ntust.edu.tw/mod/forum/view.php?id=9101"))
        assertNull(MoodleAssignmentEntries.cmidOf("https://moodle2.ntust.edu.tw/mod/assign/view.php?id=x"))
        assertNull(MoodleAssignmentEntries.cmidOf(null))
    }

    @Test
    fun `the list shows what is to come by due time, then the past, latest first, then the undated by title`() {
        val now = 1_790_000_000_000L
        val entries = listOf(
            MoodleAssignmentEntry(record(1, due = 1_789_000_000L), listed(1, 1_789_000_000_000L, completed = true, submittedAtMs = 1_788_000_000_000L)),
            MoodleAssignmentEntry(record(10), null),
            MoodleAssignmentEntry(record(3, due = 1_791_000_000L), listed(3, 1_791_000_000_000L)),
            MoodleAssignmentEntry(record(8), null),
            MoodleAssignmentEntry(record(5, due = 1_789_500_000L), listed(5, 1_789_500_000_000L)),
            MoodleAssignmentEntry(record(6, due = 1_790_500_000L), listed(6, 1_790_500_000_000L)),
        )

        val rows = MoodleAssignmentLists.rows(entries, now)

        // A8 before A10, by the number in the title, as iOS's localizedStandardCompare has them.
        assertEquals(listOf(6, 3, 5, 1, 8, 10), rows.map { it.entry.record.assignId })
        assertEquals(listOf(null, null, AssignmentStatus.OVERDUE_ACCEPTABLE, AssignmentStatus.SUBMITTED, null, null), rows.map { it.status })
    }

    @Test
    fun `a row says what Moodle says of the submission, not what the user marked`() {
        val now = 1_790_000_000_000L
        assertNull(MoodleAssignmentLists.shownStatus(listed(1, now + 1), now))
        assertEquals(AssignmentStatus.SUBMITTED, MoodleAssignmentLists.shownStatus(listed(1, now + 1, completed = true), now))
        assertEquals(
            AssignmentStatus.SUBMITTED_LATE,
            MoodleAssignmentLists.shownStatus(listed(1, now - 10, completed = true, submittedAtMs = now - 5), now),
        )
        assertEquals(AssignmentStatus.OVERDUE_ACCEPTABLE, MoodleAssignmentLists.shownStatus(listed(1, now - 10), now))
        assertEquals(
            "past the cutoff reads as overdue too, as Home's badge for the list",
            AssignmentStatus.OVERDUE_ACCEPTABLE,
            MoodleAssignmentLists.shownStatus(listed(1, now - 10, cutoffMs = now - 5), now),
        )
    }

    /** Its page then shows no submission section, as for one a round recorded. */
    @Test
    fun `a row no round recorded that takes no submission gets a record that takes none`() {
        val rows = listOf(listed(704, dueMs = 1_790_700_000_000L).copy(takesNoSubmission = true))

        assertTrue(MoodleAssignmentEntries.of("704", emptyList(), rows)!!.record.noSubmissions)
    }

    /** As its page says only that the deadline passed, and shows the grade (#891). */
    @Test
    fun `a row of one taking no submission says nothing of a submission, past due or graded`() {
        val now = 1_790_000_000_000L
        assertNull(MoodleAssignmentLists.shownStatus(listed(1, now - 10).copy(takesNoSubmission = true), now))
        assertNull(MoodleAssignmentLists.shownStatus(listed(1, now - 10, completed = true).copy(takesNoSubmission = true), now))
    }

    @Test
    fun `the section lists announcements, materials, grades, members and forums, in that order`() {
        val term = MoodleTermForums(
            listOf(5),
            listOf(
                testForum(id = 1, courseId = 5, type = "news", count = 3),
                testForum(id = 2, courseId = 5, type = "general", count = 4, unread = 1),
                testForum(id = 3, courseId = 5, type = "general", count = 0),
            ),
        )
        val members = MoodleMemberList(ownId = 1, members = listOf(member(1, "Me"), member(2, "You")))

        val rows = MoodleSections.rows(term, 5, MoodleCourseGrades(listOf(grade(1))), members, testMaterials())

        assertEquals(
            listOf(
                MoodleSectionRow(MoodleSectionRow.Kind.ANNOUNCEMENTS, 3, false),
                MoodleSectionRow(MoodleSectionRow.Kind.MATERIALS, 4, false),
                MoodleSectionRow(MoodleSectionRow.Kind.GRADES, 1, false),
                MoodleSectionRow(MoodleSectionRow.Kind.MEMBERS, 2, false),
                MoodleSectionRow(MoodleSectionRow.Kind.FORUMS, 4, true),
            ),
            rows,
        )
    }

    @Test
    fun `a folder heads its files, and a link keeps its site without www`() {
        val sections = testMaterials().sections
        assertEquals(
            listOf("f101/syllabus.pdf", "l102"),
            MoodleMaterials.rows(sections[0]).map { it.key },
        )
        val week = MoodleMaterials.rows(sections[1])
        assertEquals(listOf("d103", "f103/a/lab1.zip", "f103/b/lab2.zip"), week.map { it.key })
        assertEquals(2, (week[0] as MoodleMaterialRow.Folder).fileCount)
        assertTrue((week[1] as MoodleMaterialRow.File).inFolder)
        assertEquals("example.com", MoodleMaterials.site("https://www.example.com/ds"))
        assertEquals(3, MoodleMaterials.fileRefs(testMaterials()).size)
    }

    @Test
    fun `replies nest under the post they answer, three levels at most`() {
        val discussion = testDiscussion(1)
        val posts = listOf(
            testPost(10),
            testPost(11, parent = 10),
            testPost(12, parent = 11),
            testPost(13, parent = 12),
            testPost(14, parent = 13),
            testPost(15, parent = 10),
        )
        val entries = MoodleThreads.entries(discussion, org.ntust.app.tigerduck.network.model.moodle.MoodleDiscussionThread(1, posts))

        assertEquals(listOf(10, 11, 12, 13, 14, 15), entries.map { it.post.id })
        assertEquals(listOf(0, 1, 2, 3, 3, 1), entries.map { it.depth })
        assertEquals("Author 13", entries[4].replyingTo)
        assertNull(entries[3].replyingTo)
    }

    @Test
    fun `a reply whose parent is missing or loops still shows`() {
        val posts = listOf(
            testPost(10),
            testPost(11, parent = 99),
            testPost(12, parent = 13),
            testPost(13, parent = 12),
        )
        val entries = MoodleThreads.entries(testDiscussion(1), org.ntust.app.tigerduck.network.model.moodle.MoodleDiscussionThread(1, posts))

        assertEquals(setOf(10, 11, 12, 13), entries.map { it.post.id }.toSet())
        assertEquals(4, entries.size)
        assertEquals(0, entries.first().depth)
    }

    @Test
    fun `before its thread arrives a discussion shows its first post from the list`() {
        val entries = MoodleThreads.entries(testDiscussion(7), null)

        assertEquals(70, entries.single().post.id)
        assertEquals("D7", entries.single().post.subject)
        assertFalse(entries.single().post.isUnread)
    }

    @Test
    fun `a file's kind comes from its type, else its extension`() {
        assertEquals(MoodleFileKind.PDF, MoodleFileKind.of("application/pdf", "x"))
        assertEquals(
            MoodleFileKind.PRESENTATION,
            MoodleFileKind.of("application/vnd.openxmlformats-officedocument.presentationml.presentation", "x"),
        )
        assertEquals(MoodleFileKind.SPREADSHEET, MoodleFileKind.of("document/unknown", "grades.XLSX"))
        // Moodle's own type for .tgz and .gz, and Android's for .tgz: archives, whatever the name.
        assertEquals(MoodleFileKind.ARCHIVE, MoodleFileKind.of("application/g-zip", "x"))
        assertEquals(MoodleFileKind.ARCHIVE, MoodleFileKind.of("application/x-gtar-compressed", "x"))
        // RAR's, each of them one the viewer opens.
        for (type in listOf("application/vnd.rar", "application/x-rar-compressed", "application/x-rar", "application/rar")) {
            assertEquals(type, MoodleFileKind.ARCHIVE, MoodleFileKind.of(type, "x"))
        }
        assertEquals(MoodleFileKind.ARCHIVE, MoodleFileKind.of("document/unknown", "code.tar.xz"))
        assertEquals(MoodleFileKind.ARCHIVE, MoodleFileKind.of(null, "lab.zip"))
        assertEquals(MoodleFileKind.OTHER, MoodleFileKind.of("", "README"))
    }

    @Test
    fun `an extended assignment is listed by the student's own date, and is not overdue before it`() {
        val nowMs = 1_800_000_000_000L
        val extended = MoodleAssignmentEntry(
            record(1, due = nowMs / 1000 - 3_600),
            listed(1, nowMs - 3_600_000).copy(extensionDueDate = Date(nowMs + 7_200_000)),
        )
        val soon = MoodleAssignmentEntry(record(2, due = nowMs / 1000 + 3_600), listed(2, nowMs + 3_600_000))
        val later = MoodleAssignmentEntry(record(3, due = nowMs / 1000 + 10_800), listed(3, nowMs + 10_800_000))

        val rows = MoodleAssignmentLists.rows(listOf(later, extended, soon), nowMs)

        assertEquals(listOf(2, 1, 3), rows.map { it.entry.record.assignId })
        assertNull("still to come", rows[1].status)
    }
}
