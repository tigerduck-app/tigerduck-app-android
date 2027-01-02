package org.ntust.app.tigerduck.demo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.data.model.AssignmentStatus
import org.ntust.app.tigerduck.data.model.status
import org.ntust.app.tigerduck.data.sharing.ClassTableShare
import org.ntust.app.tigerduck.network.CourseService
import org.ntust.app.tigerduck.browser.SchoolBrowserSignIn
import org.ntust.app.tigerduck.network.model.PortalCategory
import org.ntust.app.tigerduck.network.model.PortalLink
import org.ntust.app.tigerduck.penpal.PenPalClub
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodlePage
import org.ntust.app.tigerduck.ui.screen.informationsystem.PortalSearch
import org.ntust.app.tigerduck.util.HanScript
import java.io.File
import java.time.Instant

class DemoFixtureTest {

    private val sample = """
        {
          "studentId": " b11308964 ",
          "school-password": "pw",
          "library-password": "lib",
          "libraryQr": { "content": "https://example.com", "fakeLoggedIn": true },
          "courses": [
            {
              "courseNo": "CS3005301",
              "name": { "zh": "資料結構", "en": "Data Structures" },
              "instructor": "Wang",
              "credits": 3,
              "classroom": "TR-513",
              "colorHex": "#E57373",
              "schedule": { "1": ["2", "3"], "x": ["1"] },
              "classroomMap": { "1-2": "TR-215" }
            },
            { "name": "no course number" },
            "not an object"
          ],
          "assignments": [
            { "id": "900001", "courseNo": "CS3005301", "courseName": "DS",
              "title": { "en": "Homework 3" }, "due": "2026-09-15T23:59", "completed": true },
            { "id": "900002", "due": "not a date" }
          ],
          "bulletins": [
            { "title": "Library maintenance", "org": "圖書館", "tags": ["圖書館", "維護"],
              "postedAt": "2026-09-07T14:30:00Z" }
          ],
          "calendar": [
            { "title": "開學日", "date": "2026-09-14" },
            { "title": "no date", "date": "" }
          ],
          "classmates": [
            { "studentId": " b11308965 ", "nickname": { "zh": "小鴨", "en": "Duckling" },
              "courses": [ { "courseNo": "MA2012301", "name": "Probability", "schedule": { "2": ["3"] } } ] },
            { "nickname": "no student ID", "courses": [] }
          ]
        }
    """.trimIndent()

    @Test
    fun `reads each section into the app's models, skipping malformed entries`() {
        val fixture = DemoFixture.parse(sample, DemoFixture.LANG_EN)

        val course = fixture.courses!!.single()
        assertEquals("CS3005301", course.courseNo)
        assertEquals("Data Structures", course.courseName)
        assertEquals("Wang", course.instructor)
        assertEquals(3f, course.credits, 0f)
        assertEquals("#E57373", course.customColorHex)
        assertTrue(course.scheduleJson.contains("\"1\""))
        assertFalse("a non-numeric weekday is dropped", course.scheduleJson.contains("\"x\""))

        val assignment = fixture.assignments!!.single()
        assertEquals("900001", assignment.assignmentId)
        assertTrue(assignment.isCompleted)
        assertEquals(Instant.parse("2026-09-15T15:59:00Z").toEpochMilli(), assignment.dueDate!!.time)

        val bulletin = fixture.bulletins!!.single()
        assertEquals(1, bulletin.id)
        assertEquals("demo-1", bulletin.externalId)
        assertEquals("圖書館", bulletin.canonicalOrg)
        assertEquals(listOf("圖書館", "維護"), bulletin.contentTags)

        val event = fixture.calendar!!.single()
        assertEquals("demo-cal-1", event.eventId)
        assertEquals("school", event.sourceRaw)
        assertEquals(Instant.parse("2026-09-13T16:00:00Z").toEpochMilli(), event.date.time)

        assertEquals("https://example.com", fixture.libraryQrContent)
        assertTrue(fixture.libraryFakeSignedIn)

        val classmate = fixture.classmates!!.single()
        assertEquals("B11308965", classmate.studentId)
        assertEquals("Duckling", classmate.nickname)
        assertEquals(listOf("MA2012301"), classmate.courses.map { it.courseNo })
        assertEquals("小鴨", DemoFixture.parse(sample, DemoFixture.LANG_ZH).classmates!!.single().nickname)
    }

    @Test
    fun `picks the requested language and falls back to the other`() {
        val zh = DemoFixture.parse(sample, DemoFixture.LANG_ZH)
        assertEquals("資料結構", zh.courses!!.single().courseName)
        assertEquals("Homework 3", zh.assignments!!.single().title)
    }

    @Test
    fun `an absent section is null, not empty`() {
        val fixture = DemoFixture.parse("{}", DemoFixture.LANG_EN)
        assertNull(fixture.courses)
        assertNull(fixture.assignments)
        assertNull(fixture.bulletins)
        assertNull(fixture.calendar)
        assertNull(fixture.classmates)
        assertFalse(fixture.libraryFakeSignedIn)
    }

    @Test
    fun `matches the student id the way login normalizes it, and the password exactly`() {
        val fixture = DemoFixture.parse(sample, DemoFixture.LANG_EN)
        assertTrue(fixture.matches("B11308964", "pw"))
        assertTrue(fixture.matches("  b11308964", "pw"))
        assertFalse(fixture.matches("B11308964", "PW"))
        assertFalse(fixture.matches("B11308964", "pw "))
        assertFalse(fixture.matches("B11308965", "pw"))
    }

    @Test
    fun `the pen pal is read with their courses, clubs and assignments, skipping malformed entries`() {
        val json = """
            {"penPals": [{
              "studentId": " b11308966 ",
              "name": {"zh": "林小虎", "en": "Lin Hsiao-Hu"},
              "courses": [
                {"courseNo": "CS3005301", "name": {"zh": "資料結構", "en": "Data Structures"},
                 "colorHex": "#4DB6AC", "schedule": {"1": ["2", "3"]}},
                {"name": "no course number"}
              ],
              "clubs": [{"id": 990002, "colorHex": "#4DD0E1"}, {"id": 990003}, {"colorHex": "#000000"}],
              "assignments": [
                {"id": 910001, "courseNo": "CS3005301", "title": {"zh": "作業三", "en": "Homework 3"},
                 "due": "2026-10-15T23:59", "description": {"zh": "實作", "en": "Implement"}},
                {"id": 910002, "courseNo": "CS3011301", "title": "Lab 1", "due": "not a date"},
                {"courseNo": "CS3005301", "title": "no id", "due": "2026-10-15T23:59"},
                {"id": 910003, "title": "no course", "due": "2026-10-15T23:59"}
              ]
            }]}
        """.trimIndent()

        val penPal = DemoFixture.parse(json, DemoFixture.LANG_EN).penPals!!.single()

        assertEquals("B11308966", penPal.studentId)
        assertEquals("Lin Hsiao-Hu", penPal.name)
        assertEquals(listOf("Data Structures"), penPal.courses!!.map { it.courseName })
        assertEquals("#4DB6AC", penPal.courses.single().customColorHex)
        assertEquals(listOf(PenPalClub(990002, "#4DD0E1"), PenPalClub(990003, null)), penPal.clubs)
        assertEquals(listOf(910001L, 910002L), penPal.assignments.map { it.id })
        val (homework, lab) = penPal.assignments
        assertEquals("CS3005301", homework.courseNo)
        assertEquals("Homework 3", homework.title)
        assertEquals(Instant.parse("2026-10-15T15:59:00Z"), homework.due)
        assertEquals("Implement", homework.description)
        assertNull("a due time that does not read is none", lab.due)
        assertEquals("", lab.description)

        val zh = DemoFixture.parse(json, DemoFixture.LANG_ZH).penPals!!.single()
        assertEquals("林小虎", zh.name)
        assertEquals("作業三", zh.assignments.first().title)
        assertEquals("資料結構", zh.courses!!.single().courseName)
    }

    @Test
    fun `a pen pal without a student ID or a name is none`() {
        assertEquals(emptyList<Any>(), DemoFixture.parse("""{"penPals": [{"name": "Lin"}]}""", DemoFixture.LANG_EN).penPals)
        assertEquals(emptyList<Any>(), DemoFixture.parse("""{"penPals": [{"studentId": "B11308966"}]}""", DemoFixture.LANG_EN).penPals)
        assertNull(DemoFixture.parse("{}", DemoFixture.LANG_EN).penPals)
    }

    /** As the iPhone's DemoTime.date reads the shared file: an ISO 8601 instant is that instant, a time without a zone Taipei's. */
    @Test
    fun `a due time with a zone or an offset reads as that instant`() {
        val json = """
            {"penPals": [{"studentId": "B11308966", "name": "Lin", "assignments": [
                {"id": 910001, "courseNo": "CS3005301", "title": "HW", "due": "2026-10-15T15:59:00Z"},
                {"id": 910002, "courseNo": "CS3005301", "title": "HW", "due": "2026-10-15T23:59:00+08:00"},
                {"id": 910003, "courseNo": "CS3005301", "title": "HW", "due": "2026-10-15T23:59"},
                {"id": 910004, "courseNo": "CS3005301", "title": "HW", "due": "2026-10-15T23:59:00+0800"}]}],
             "assignments": [{"id": "900001", "courseNo": "CS3005301", "title": "HW", "due": "2026-10-15T15:59:00Z"}]}
        """.trimIndent()

        val fixture = DemoFixture.parse(json, DemoFixture.LANG_EN)

        val due = Instant.parse("2026-10-15T15:59:00Z")
        assertEquals(listOf(due, due, due, due), fixture.penPals!!.single().assignments.map { it.due })
        assertEquals(due.toEpochMilli(), fixture.assignments!!.single().dueDate!!.time)
    }

    /** A club's or an assignment's id that is no whole number, or no Int for a club, is skipped rather than cut to another's. */
    @Test
    fun `a pen pal's club or assignment whose id is not a whole number is skipped`() {
        val json = """
            {"penPals": [{"studentId": "B11308966", "name": "Lin",
                "clubs": [{"id": 990002.9}, {"id": 4294967298}, {"id": 990003.0}],
                "assignments": [
                    {"id": 910001.5, "courseNo": "CS3005301", "title": "HW", "due": "2026-10-15T23:59"},
                    {"id": 910002, "courseNo": "CS3005301", "title": "HW", "due": "2026-10-15T23:59"}]}]}
        """.trimIndent()

        val penPal = DemoFixture.parse(json, DemoFixture.LANG_EN).penPals!!.single()

        assertEquals(listOf(PenPalClub(990003, null)), penPal.clubs)
        assertEquals(listOf(910002L), penPal.assignments.map { it.id })
    }

    @Test
    fun `the library sign-in takes the same id with the library password`() {
        val fixture = DemoFixture.parse(sample, DemoFixture.LANG_EN)
        assertTrue(fixture.matchesLibrary("  b11308964", "lib"))
        assertFalse(fixture.matchesLibrary("B11308964", "pw"))
        assertFalse(fixture.matches("B11308964", "lib"))
        assertFalse(fixture.matchesLibrary("B11308965", "lib"))
    }

    @Test
    fun `the Moodle section is read into the app's models`() {
        val json = """
            {"moodle": {"ownMemberId": 1, "courses": [
              {"courseNo": "CS3005301", "moodleId": 5,
               "summary": {"zh": "<p>摘要</p>", "en": "<p>Summary</p>"},
               "announcements": [
                 {"id": 7, "created": "2026-09-14T09:00", "pinned": true, "unread": true,
                  "title": {"en": "Syllabus"}, "message": {"en": "<p>Hi <b>all</b></p>"},
                  "attachments": [{"name": "a.pdf", "size": 10, "mime": "application/pdf"}]},
                 {"title": "no date"}],
               "grades": [{"name": "HW1", "module": "assign", "grade": "90", "max": 100},
                          {"type": "course", "grade": "90", "max": 100}],
               "members": [{"id": 1, "name": "B1 @ Me", "role": "student"}, {"name": "no id"}]},
              {"moodleId": 6}
            ]}}
        """.trimIndent()
        val moodle = DemoFixture.parse(json, DemoFixture.LANG_ZH).moodle!!

        val course = moodle.courses.single()
        assertEquals("<p>摘要</p>", course.summaryHtml)
        val announcement = course.announcements.single()
        assertEquals("Syllabus", announcement.title)
        assertEquals("Hi all", announcement.preview)
        assertTrue(announcement.isPinned)
        assertEquals(1, announcement.unreadCount)
        assertEquals("a.pdf", announcement.attachments.single().name)
        assertEquals(listOf("mod", "course"), course.grades.map { it.type })
        assertEquals(listOf(1), course.members.map { it.id })
    }

    @Test
    fun `a Moodle course's assignments are read with their submissions, comments and group`() {
        val json = """
            {"assignments": [
               {"id": "900001", "courseNo": "CS3005301", "courseName": "DS", "title": {"en": "HW 3"}, "due": "2026-09-15T23:59"},
               {"id": "900002", "courseNo": "CS3005301", "courseName": "DS", "title": "Lab 2", "due": "2026-09-18T18:00", "completed": true}],
             "moodle": {"ownMemberId": 1, "courses": [
              {"courseNo": "CS3005301", "moodleId": 5, "assignments": [
                 {"id": 900001, "cmid": 950001, "intro": {"en": "<p>Balance <b>trees</b></p>"},
                  "attachments": [{"name": "hw3.pdf", "size": 12, "mime": "application/pdf"}]},
                 {"id": 900002, "cmid": 950002, "teamSubmission": true,
                  "submission": {"status": "submitted", "time": "2026-09-17T20:10",
                    "files": [{"name": "lab2.zip", "size": 2048, "mime": "application/zip"}],
                    "text": {"en": "<p>See the zip.</p>"}, "group": {"id": 31, "name": {"en": "Group 3"}},
                    "comments": [{"author": "T0001 @ Teacher", "time": "2026-09-18T09:00", "content": {"en": "<p>Thanks</p>"}}],
                    "grade": {"grade": "92.00 / 100.00", "gradedAt": "2026-09-19T10:30", "feedback": {"en": "<p>Neat.</p>"}}}},
                 {"id": 900009, "cmid": 950009, "noSubmissions": true},
                 {"cmid": 1}]}
            ]}}
        """.trimIndent()
        val fixture = DemoFixture.parse(json, DemoFixture.LANG_EN)

        val assignments = fixture.moodle!!.courses.single().assignments
        assertEquals(listOf(900001, 900002, 900009), assignments.map { it.id })
        val hw3 = assignments[0]
        assertEquals(950001, hw3.cmid)
        assertEquals("<p>Balance <b>trees</b></p>", hw3.intro)
        assertEquals("hw3.pdf", hw3.attachments.single().name)
        assertTrue(hw3.attachments.single().url.startsWith("https://moodle2.ntust.edu.tw/webservice/pluginfile.php/"))
        assertNull("no record on Moodle yet", hw3.submission)
        assertFalse(hw3.teamSubmission)

        val lab2 = assignments[1]
        assertTrue(lab2.teamSubmission)
        val submission = lab2.submission!!
        assertTrue(submission.isSubmitted)
        assertEquals(Instant.parse("2026-09-17T12:10:00Z").epochSecond, submission.submittedAt)
        assertEquals("lab2.zip", submission.files.single().name)
        assertEquals("<p>See the zip.</p>", submission.onlineText)
        assertEquals(31, submission.groupId)
        assertEquals("Group 3", submission.groupName)
        assertTrue(submission.takesComments)
        val comment = submission.comments!!.single()
        assertEquals("T0001 @ Teacher", comment.authorName)
        assertEquals("<p>Thanks</p>", comment.content)
        assertEquals(Instant.parse("2026-09-18T01:00:00Z").epochSecond, comment.created)
        val grade = submission.grade!!
        assertEquals("92.00 / 100.00", grade.grade)
        assertEquals(Instant.parse("2026-09-19T02:30:00Z").epochSecond, grade.gradedAt)
        assertEquals("<p>Neat.</p>", grade.feedback)
        assertNull("a submission without a grade has none", hw3.submission?.grade)
        assertTrue(assignments[2].noSubmissions)

        val records = DemoMoodleFixture.records(fixture.moodle, fixture.assignments!!)
        assertEquals("one with no Home row is left out", listOf(900001, 900002), records.map { it.assignId })
        assertEquals("HW 3", records[0].name)
        assertEquals(Instant.parse("2026-09-15T15:59:00Z").epochSecond, records[0].dueDate)
        assertEquals(5, records[0].courseId)
        assertEquals(950001, records[0].cmid)
        assertEquals("<p>Balance <b>trees</b></p>", records[0].intro)
        assertTrue(records[1].teamSubmission)
    }

    @Test
    fun `a file without credentials never matches`() {
        val fixture = DemoFixture.parse("""{ "studentId": "B1" }""", DemoFixture.LANG_EN)
        assertFalse(fixture.matches("B1", ""))
        assertFalse(fixture.matchesLibrary("B1", ""))
        assertFalse(DemoFixture.parse("{}", DemoFixture.LANG_EN).matches("", ""))
    }

    @Test
    fun `the Information System's services are read for both of the portal's pages, whatever the language`() {
        val json = """
            { "informationSystem": [
              { "category": "service-1", "name": { "zh": "選課系統", "en": "Course Selection" }, "url": "https://courseselection.ntust.edu.tw/" },
              { "category": "service-6", "name": "Software",
                "url": { "zh": "https://software.ntust.edu.tw/?lang=zh-tw", "en": "https://software.ntust.edu.tw/?lang=en" } },
              { "category": "service-9", "name": "Lost", "url": "https://lost.ntust.edu.tw/" },
              { "category": "service-6", "url": "https://nameless.ntust.edu.tw/" }
            ] }
        """.trimIndent()

        val pages = DemoFixture.parse(json, DemoFixture.LANG_EN).informationSystem!!

        assertEquals(
            listOf(
                PortalLink(PortalCategory.CURRICULUM, "選課系統", "https://courseselection.ntust.edu.tw/"),
                PortalLink(PortalCategory.RESOURCES, "Software", "https://software.ntust.edu.tw/?lang=zh-tw"),
            ),
            pages[DemoFixture.LANG_ZH],
        )
        assertEquals(
            listOf(
                PortalLink(PortalCategory.CURRICULUM, "Course Selection", "https://courseselection.ntust.edu.tw/"),
                PortalLink(PortalCategory.RESOURCES, "Software", "https://software.ntust.edu.tw/?lang=en"),
            ),
            pages[DemoFixture.LANG_EN],
        )
        assertNull(DemoFixture.parse("{}", DemoFixture.LANG_EN).informationSystem)
    }

    @Test
    fun `each shipped assignment has its Moodle page and, handed in, when`() {
        val fixture = DemoFixture.parse(File("src/main/assets/demo.json").readText(), DemoFixture.LANG_EN)
        val onMoodle = fixture.moodle!!.courses.flatMap { it.assignments }.associateBy { it.id.toString() }

        for (row in fixture.assignments!!) {
            val assignment = onMoodle.getValue(row.assignmentId)
            assertEquals(row.title, MoodlePage.webUrl(MoodlePage.assignment(assignment.cmid)), row.moodleUrl)
            assertEquals(row.title, assignment.submission?.modified.takeIf { row.isCompleted }, row.submittedAt?.let { it.time / 1000 })
        }
        assertEquals("the one handed in late", listOf("900601"), fixture.assignments.filter { it.status() == AssignmentStatus.SUBMITTED_LATE }.map { it.assignmentId })
    }

    @Test
    fun `an assignment with nothing on the demo's Moodle has no page there`() {
        val assignments = DemoFixture.parse(
            """{"assignments": [{"id": "1", "courseNo": "CS3005301", "title": "HW", "due": "2026-10-15T23:59", "completed": true}]}""",
            DemoFixture.LANG_EN,
        ).assignments!!

        assertNull(assignments.single().moodleUrl)
        assertNull(assignments.single().submittedAt)
    }

    @Test
    fun `the shipped demo lists services in every category, each a school page on both of the portal's pages`() {
        val pages = DemoFixture.parse(File("src/main/assets/demo.json").readText(), DemoFixture.LANG_ZH).informationSystem!!
        val zh = pages.getValue(DemoFixture.LANG_ZH)
        val en = pages.getValue(DemoFixture.LANG_EN)

        assertEquals(PortalCategory.entries.toSet(), zh.map { it.category }.toSet())
        assertTrue("each page in its own language", zh.all { HanScript.containsHan(it.name) } && en.none { HanScript.containsHan(it.name) })
        // Each opens in the TigerDuck browser, which shows a page made for it (DemoSchoolPagesTest).
        assertTrue((zh + en).all { SchoolBrowserSignIn.isSchool(it.url) })
        // And pairs with the other page's, so a search in either language finds it.
        assertTrue(PortalSearch.pairs(zh, en).all { it.shown != null && it.other != null })
    }

    private fun root() = com.google.gson.JsonParser.parseString(File("src/main/assets/demo.json").readText()).asJsonObject

    @Test
    fun `the shipped demo account parses in full`() {
        val json = File("src/main/assets/demo.json").readText()
        for (lang in listOf(DemoFixture.LANG_EN, DemoFixture.LANG_ZH)) {
            val fixture = DemoFixture.parse(json, lang)
            assertEquals(8, fixture.courses!!.size)
            assertEquals(24, fixture.assignments!!.size)
            assertEquals(12, fixture.bulletins!!.size)
            assertEquals(25, fixture.calendar!!.size)
            assertTrue(fixture.libraryFakeSignedIn)
            assertTrue(fixture.courses.all { it.courseName.isNotBlank() })
            val moodle = fixture.moodle!!
            assertEquals(8, moodle.courses.size)
            val courseNos = fixture.courses.map { it.courseNo }
            assertTrue("every Moodle course is a course on the timetable", moodle.courses.all { it.courseNo in courseNos })
            val pages = moodle.courses.flatMap { it.assignments }
            assertEquals(
                "every assignment on Home has a page",
                fixture.assignments.map { it.assignmentId }.toSet(),
                pages.map { it.id.toString() }.toSet(),
            )
            assertTrue("each page has a description", pages.all { it.intro.isNotBlank() })
            assertTrue("one of them was handed in, with a comment", pages.any { it.submission?.isSubmitted == true && !it.submission.comments.isNullOrEmpty() })
            assertTrue("and graded, with feedback", pages.any { it.submission?.grade?.grade != null && it.submission.grade.feedback != null })
            assertTrue("one of them was not", pages.any { it.submission?.isSubmitted != true })
            assertTrue(moodle.courses.all { c -> c.announcements.all { it.title.isNotBlank() && it.created > 0 } })
            assertTrue("the student is among each course's members",
                moodle.courses.all { c -> c.members.any { it.id == moodle.ownMemberId } })
            val classmates = fixture.classmates!!
            assertEquals(2, classmates.size)
            // A share code names each classmate and carries each course, so the import is real.
            assertTrue(classmates.all { ClassTableShare.canName(it.studentId) })
            assertTrue(classmates.flatMap { it.courses }.all { CourseService.isCourseNo(it.courseNo) })
            assertTrue(classmates.none { it.studentId == root().get("studentId").asString.uppercase() })
            // The pen pals as the iPhone's demo has them, each a case of the page: everything shared,
            // some switches off, paused, no class table shared, and no assignment left.
            val penPals = fixture.penPals!!
            assertEquals(5, penPals.size)
            assertEquals(if (lang == DemoFixture.LANG_ZH) "林小虎" else "Lin Hsiao-Hu", penPals.first().name)
            assertEquals(if (lang == DemoFixture.LANG_ZH) "小虎" else "Hsiao-Hu", penPals.first().nickname)
            assertTrue(penPals.all { ClassTableShare.canName(it.studentId) && it.pairedAt != null })
            assertTrue("no pen pal is a classmate", penPals.none { p -> classmates.any { it.studentId == p.studentId } })
            assertEquals(1, penPals.count { it.pausedBy == "them" })
            assertEquals(1, penPals.count { it.courses == null })
            assertTrue(penPals.flatMap { it.courses.orEmpty() }.all { CourseService.isCourseNo(it.courseNo) && it.customColorHex != null })
            assertTrue(
                "each club they share is a club of the directory",
                penPals.flatMap { it.clubs }.all { c -> fixture.clubs!!.any { it.id == c.id } },
            )
            assertTrue(penPals.all { p ->
                p.assignments.all { a -> a.due != null && a.description.isNotBlank() && p.courses!!.any { it.courseNo == a.courseNo } }
            })
        }
        // Read back from the file rather than repeated here, so a new
        // password there needs no edit to this test.
        val root = com.google.gson.JsonParser.parseString(json).asJsonObject
        val fixture = DemoFixture.parse(json, DemoFixture.LANG_EN)
        val id = root.get("studentId").asString
        assertTrue(fixture.matches(id, root.get("school-password").asString))
        assertTrue(fixture.matchesLibrary(id, root.get("library-password").asString))
    }

    @Test
    fun `a grade that names its assignment opens that assignment in Moodle`() {
        val course = DemoFixture.parse(File("src/main/assets/demo.json").readText(), DemoFixture.LANG_EN).moodle!!.courses.first()

        assertEquals(listOf(950101, 950102, 950103, 950104), course.grades.filter { it.module == "assign" }.map { it.cmid })
        assertTrue(course.assignments.map { it.cmid }.containsAll(listOf(950101, 950102, 950103, 950104)))
        assertNull("the total is no activity", course.grades.single { it.type == "course" }.cmid)
    }
}
