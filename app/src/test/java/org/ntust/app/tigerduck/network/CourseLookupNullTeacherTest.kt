package org.ntust.app.tigerduck.network

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * QueryCourse names no teacher for a course it has not staffed yet: 115-2's AI6002301 and
 * AS5026701 came back with `"CourseTeacher": null`. Gson put that null behind the non-null
 * `courseTeacher`, `Course.fromSchedule` threw on it, and the lookup fell back to a course with no
 * times, a blank row on the class table. Such a row reads as a course with no teacher, its own
 * times and room kept. Made-up names.
 */
class CourseLookupNullTeacherTest {

    private fun response(body: String) = Response.Builder()
        .request(Request.Builder().url("https://querycourse.ntust.edu.tw/QueryCourse/api/courses").build())
        .protocol(Protocol.HTTP_1_1)
        .code(200)
        .message("")
        .body(body.toResponseBody("application/json".toMediaType()))
        .build()

    /** One of QueryCourse's rows, every key as the school sends it; [teacher] is the raw JSON, or null to leave the key out. */
    private fun row(courseNo: String, teacher: String?, node: String, room: String = "IB-505") = buildString {
        append("""{"Semester":"1152","CourseNo":"$courseNo","CourseName":"Made-up Seminar",""")
        if (teacher != null) append(""""CourseTeacher":$teacher,""")
        append(""""Dimension":"","CreditPoint":"3","RequireOption":"E","AllYear":"H","ChooseStudent":12,""")
        append(""""Restrict1":"9999","Restrict2":"30","CourseTimes":"3","PracticalTimes":"0",""")
        append(""""ClassRoomNo":"$room","Node":"$node","Contents":""}""")
    }

    private fun lookUp(courseNo: String, body: String) =
        CourseService.lookedUp(courseNo, CourseService.lookupAnswer(response(body)), moodle = null, kept = null, CourseService::courseFrom)

    @Test
    fun `a teacher sent as null reads as none, and the course keeps its times and room`() {
        val lookup = lookUp("AI6002301", "[${row("AI6002301", "null", "T6,T7")},${row("AI6002301", "null", "R2", room = "TR-313")}]")

        assertTrue(lookup.answered)
        val course = lookup.course!!
        assertEquals("", course.instructor)
        assertEquals("Made-up Seminar", course.courseName)
        assertEquals(mapOf(2 to listOf("6", "7"), 4 to listOf("2")), course.schedule)
        assertEquals("IB-505, TR-313", course.classroom)
        assertEquals(3f, course.credits)
        assertEquals("1152AI6002301", course.moodleIdNumber)
    }

    @Test
    fun `a row without the teacher's key reads the same`() {
        val lookup = lookUp("AS5026701", "[${row("AS5026701", teacher = null, node = "M3,M4")}]")

        assertTrue(lookup.answered)
        assertEquals("", lookup.course?.instructor)
        assertEquals(mapOf(1 to listOf("3", "4")), lookup.course?.schedule)
    }

    @Test
    fun `a teacher the school names is kept`() {
        assertEquals("Made-up Teacher", lookUp("CS1001301", "[${row("CS1001301", "\"Made-up Teacher\"", "M3")}]").course?.instructor)
    }

    @Test
    fun `a missing term or credit reads as empty, and a row with no number or name is left out`() {
        val rows = CourseService.lookupAnswer(
            response("""[{"CourseNo":"AI6002301","CourseName":"Made-up Seminar","Semester":null,"CreditPoint":null},{"CourseName":"No number"},{"CourseNo":"X"},null]"""),
        )

        assertEquals(listOf("AI6002301"), rows.map { it.courseNo })
        assertEquals(listOf(""), rows.map { it.semester })
        assertEquals(listOf(""), rows.map { it.creditPoint })
        assertEquals(listOf(""), rows.map { it.courseTeacher })
        assertEquals(0f, CourseService.courseFrom(rows, moodle = null).credits)
    }
}
