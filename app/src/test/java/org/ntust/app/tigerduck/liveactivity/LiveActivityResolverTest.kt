package org.ntust.app.tigerduck.liveactivity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.ntust.app.tigerduck.AppConstants
import org.ntust.app.tigerduck.AppLink
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture.changes
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture.row
import org.ntust.app.tigerduck.shared.timeline.CourseChanges
import org.ntust.app.tigerduck.data.OutstandingAssignments
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.util.JvmContext
import java.time.ZonedDateTime
import java.util.Date

/**
 * The "assignment due soon" Live Update over what LiveActivityManager hands
 * the resolver: the outstanding assignments, not every cached one; which
 * scenario wins when several apply; what a tap on each opens; and the
 * classes as the school's course changes leave them.
 */
class LiveActivityResolverTest {

    private val now = Date(1_700_000_000_000)
    private lateinit var preferences: LiveActivityPreferences

    @Before
    fun setUp() {
        preferences = LiveActivityPreferences(JvmContext())
    }

    private fun dueInHours(id: String, hours: Long) = Assignment(
        assignmentId = id,
        courseNo = "CS1001301",
        courseName = "Course",
        title = "Task $id",
        dueDate = Date(now.time + hours * 3_600_000),
    )

    private fun resolve(assignments: List<Assignment>) = LiveActivityResolver().resolve(
        courses = emptyList(),
        assignments = assignments,
        skippedDates = emptyMap(),
        preferences = preferences,
        accentHex = 0,
        now = now,
        online = "Online",
    )

    @Test
    fun `an ignored assignment due soon starts nothing`() {
        val all = listOf(dueInHours("ignored", 1))

        val snapshot = resolve(OutstandingAssignments.of(all, setOf("ignored")))

        assertNull(snapshot)
    }

    @Test
    fun `the next outstanding assignment is shown, not an earlier one ignored`() {
        val all = listOf(dueInHours("ignored", 1), dueInHours("open", 2))

        val snapshot = resolve(OutstandingAssignments.of(all, setOf("ignored")))

        assertEquals("assignment-open", snapshot?.sourceId)
    }

    @Test
    fun `an assignment with no due date starts no Live Update`() {
        val undated = dueInHours("undated", 1).copy(dueDate = null)

        assertNull(resolve(listOf(undated)))
        assertEquals("assignment-dated", resolve(listOf(undated, dueInHours("dated", 2)))?.sourceId)
    }

    // A course meeting twice on Mondays, in a different room each time.
    private val twice = Course.fromSchedule(
        courseNo = "CS2001301",
        courseName = "Data Structures",
        classroom = "TR-313, TR-412",
        schedule = mapOf(1 to listOf("3", "4", "7", "8")),
        classroomMap = mapOf(
            "1-3" to "TR-313", "1-4" to "TR-313",
            "1-7" to "TR-412", "1-8" to "TR-412",
        ),
    )

    // 2026-10-12 is a Monday.
    private fun mondayAt(hour: Int, minute: Int) = Date.from(
        ZonedDateTime.of(2026, 10, 12, hour, minute, 0, 0, AppConstants.TAIPEI_ZONE).toInstant()
    )

    private fun resolveClass(at: Date) = LiveActivityResolver().resolve(
        courses = listOf(twice),
        assignments = emptyList(),
        skippedDates = emptyMap(),
        preferences = preferences,
        accentHex = 0,
        now = at,
        online = "Online",
    )

    @Test
    fun `the morning block of a course meeting twice shows its own room`() {
        val snapshot = resolveClass(mondayAt(10, 30))!!

        assertEquals("10:20\u202F–\u200912:10", snapshot.subtitle)
        assertEquals("TR-313", snapshot.locationText)
        assertEquals("class-CS2001301-3", snapshot.sourceId)
    }

    @Test
    fun `the afternoon block of a course meeting twice is a block of its own`() {
        val snapshot = resolveClass(mondayAt(15, 0))!!

        assertEquals("14:20\u202F–\u200916:20", snapshot.subtitle)
        assertEquals("TR-412", snapshot.locationText)
        assertEquals("class-CS2001301-7", snapshot.sourceId)
    }

    // Wednesday 16 September 2026 in Taipei; the course meets periods 3–4,
    // 10:20–12:10.
    private fun taipei(hour: Int, minute: Int): Date = Date.from(
        ZonedDateTime.of(2026, 9, 16, hour, minute, 0, 0, AppConstants.TAIPEI_ZONE).toInstant()
    )

    private val wednesdayCourse = Course(
        courseNo = "CS3005301",
        courseName = "Data Structures",
        scheduleJson = """{"3":["3","4"]}""",
    )

    private fun dueAt(id: String, due: Date) = Assignment(
        assignmentId = id,
        courseNo = "CS3204301",
        courseName = "Operating Systems",
        title = "Lab $id",
        dueDate = due,
    )

    private fun resolveAt(at: Date, assignments: List<Assignment>) = LiveActivityResolver().resolve(
        courses = listOf(wednesdayCourse),
        assignments = assignments,
        skippedDates = emptyMap(),
        preferences = preferences,
        accentHex = 0,
        now = at,
        online = "Online",
    )

    private fun swipeAway(snapshot: LiveActivitySnapshot?) =
        assertTrue(preferences.dismiss(snapshot!!.dismissalKey(), preferences.swipedUnder(), today = "2026-09-16"))

    // Overlaps [wednesdayCourse]: period 4 alone, 11:20–12:10, or as long with period 5 too.
    private fun resolveOverlapping(at: Date, periods: List<String> = listOf("4")) = LiveActivityResolver().resolve(
        courses = listOf(wednesdayCourse, Course.fromSchedule("CS4001301", "Compilers", schedule = mapOf(3 to periods))),
        assignments = emptyList(),
        skippedDates = emptyMap(),
        preferences = preferences,
        accentHex = 0,
        now = at,
        online = "Online",
    )

    @Test
    fun `a class swiped away gives way to another at the same time`() {
        assertEquals("class-CS3005301-3", resolveOverlapping(taipei(11, 30))?.sourceId)
        swipeAway(resolveOverlapping(taipei(10, 30)))

        // The next one's lead-in still waits for the class going on, in which it would chime.
        assertEquals("class-CS3005301-3", resolveOverlapping(taipei(11, 10))?.sourceId)
        assertEquals("class-CS4001301-4", resolveOverlapping(taipei(11, 30))?.sourceId)
    }

    @Test
    fun `a lead-in swiped away gives way to that of a class starting with it`() {
        val at = taipei(10, 10)
        assertEquals("prep-CS3005301-3", resolveOverlapping(at, listOf("3"))?.sourceId)
        swipeAway(resolveOverlapping(at, listOf("3")))

        assertEquals("prep-CS4001301-3", resolveOverlapping(at, listOf("3"))?.sourceId)
    }

    @Test
    fun `a deadline swiped away gives way to the next one, then to the class under it`() {
        val due = listOf(dueAt("2", taipei(12, 30)), dueAt("1", taipei(12, 0)))
        swipeAway(resolveAt(taipei(10, 30), due))
        assertEquals("assignment-2", resolveAt(taipei(10, 30), due)?.sourceId)

        swipeAway(resolveAt(taipei(10, 30), due))
        assertEquals("class-CS3005301-3", resolveAt(taipei(10, 30), due)?.sourceId)
    }

    @Test
    fun `a due-soon assignment shows during class, as on the iPhone`() {
        val at = taipei(10, 30)

        val snapshot = resolveAt(at, listOf(dueAt("900002", taipei(14, 0))))

        assertEquals(LiveActivityScenario.ASSIGNMENT_URGENT, snapshot?.scenario)
        assertEquals("assignment-900002", snapshot?.sourceId)
    }

    @Test
    fun `a due-soon assignment shows while a class is about to start`() {
        val at = taipei(10, 10)

        val snapshot = resolveAt(at, listOf(dueAt("900002", taipei(14, 0))))

        assertEquals(LiveActivityScenario.ASSIGNMENT_URGENT, snapshot?.scenario)
    }

    @Test
    fun `a deadline knows whether a class is going on under it`() {
        val due = listOf(dueAt("900002", taipei(14, 0)))

        val during = resolveAt(taipei(11, 0), due)
        val justAfter = resolveAt(Date(taipei(12, 10).time + 1_000), due)
        val before = resolveAt(taipei(10, 10), due)

        assertEquals(LiveActivityScenario.ASSIGNMENT_URGENT, justAfter?.scenario)
        assertEquals(true, during?.duringClass)
        assertEquals(false, justAfter?.duringClass)
        assertEquals(false, before?.duringClass)
    }

    @Test
    fun `the class itself is going on, and a class about to start is not`() {
        preferences.showAssignment = false

        assertEquals(true, resolveAt(taipei(11, 0), emptyList())?.duringClass)
        assertEquals(false, resolveAt(taipei(10, 10), emptyList())?.duringClass)
    }

    @Test
    fun `with the assignment scenario off, the class shows`() {
        preferences.showAssignment = false

        val inClass = resolveAt(taipei(10, 30), listOf(dueAt("900002", taipei(14, 0))))
        val preparing = resolveAt(taipei(10, 10), listOf(dueAt("900002", taipei(14, 0))))

        assertEquals(LiveActivityScenario.IN_CLASS, inClass?.scenario)
        assertEquals(LiveActivityScenario.CLASS_PREPARING, preparing?.scenario)
    }

    @Test
    fun `an assignment due beyond the lead time leaves the class showing`() {
        val snapshot = resolveAt(taipei(10, 30), listOf(dueAt("900002", taipei(23, 59))))

        assertEquals(LiveActivityScenario.IN_CLASS, snapshot?.scenario)
    }

    @Test
    fun `the due-soon Live Update opens its assignment, and a class the class table`() {
        val assignment = resolveAt(taipei(10, 30), listOf(dueAt("900002", taipei(14, 0))))
        preferences.showAssignment = false
        val inClass = resolveAt(taipei(10, 30), emptyList())
        val preparing = resolveAt(taipei(10, 10), emptyList())

        assertEquals(AppLink.Assignment("900002"), assignment?.link)
        assertEquals(AppLink.ClassTable, inClass?.link)
        assertEquals(AppLink.ClassTable, preparing?.link)
    }

    @Test
    fun `an extended assignment counts down to its extension`() {
        val extended = dueInHours("extended", -1).copy(extensionDueDate = Date(now.time + 2 * 3_600_000))

        val snapshot = resolve(listOf(extended))

        assertEquals("assignment-extended", snapshot?.sourceId)
        assertEquals(extended.extensionDueDate, snapshot?.countdownTarget)
    }

    // The school's course changes, over the iPhone suite's course: CC900 meets on Thursday
    // 2026-11-05, periods 2 to 4 (09:10–12:10) and 7 to 8 (14:20–16:20), in T4-501.

    private val morning = listOf("2", "3", "4")

    private fun thursdayAt(time: String): Date = Date.from(CourseChangeFixture.at(time))

    private fun resolveThursday(time: String, changes: CourseChanges) = LiveActivityResolver().resolve(
        courses = listOf(CourseChangeFixture.course()),
        assignments = emptyList(),
        skippedDates = emptyMap(),
        preferences = preferences,
        accentHex = 0,
        now = thursdayAt(time),
        changes = changes,
        online = "Online",
    )

    @Test
    fun `the Live Update passes over a cancelled class and shows the changed room and start`() {
        val changes = changes(
            row(1, "cancelled", periods = morning),
            row(2, "room", periods = listOf("7", "8"), values = mapOf("room" to "TR-313")),
            row(3, "start", periods = listOf("7", "8"), values = mapOf("start" to "14:00")),
        )

        assertEquals(LiveActivityScenario.IN_CLASS, resolveThursday("10:00", CourseChanges.EMPTY)?.scenario)
        assertNull("not preparing for the cancelled class", resolveThursday("09:00", changes))
        assertNull("not in the cancelled class", resolveThursday("10:00", changes))
        val preparing = resolveThursday("13:50", changes)!!
        assertEquals(LiveActivityScenario.CLASS_PREPARING, preparing.scenario)
        assertEquals("prep-CC900-7", preparing.sourceId)
        assertEquals("TR-313", preparing.locationText)
        assertEquals("14:00\u202F–\u200916:20", preparing.subtitle)
        assertEquals(thursdayAt("14:00"), preparing.countdownTarget)
        assertEquals(LiveActivityScenario.IN_CLASS, resolveThursday("14:05", changes)?.scenario)
        assertEquals(LiveActivityScenario.CLASS_PREPARING, resolveThursday("14:05", CourseChanges.EMPTY)?.scenario)
    }

    @Test
    fun `the next class boundaries are the changed class's`() {
        val changes = changes(
            row(1, "cancelled", periods = morning),
            row(2, "start", periods = listOf("7", "8"), values = mapOf("start" to "14:00")),
        )

        val slots = LiveActivityResolver().todaySlotsAfter(
            listOf(CourseChangeFixture.course()), thursdayAt("07:00"), changes = changes,
        )

        assertEquals(listOf(thursdayAt("14:00") to thursdayAt("16:20")), slots.map { it.start to it.end })
    }

    @Test
    fun `the lead window opens exactly where whole seconds rounded down first fit the lead`() {
        val target = thursdayAt("09:10").time
        for (lead in listOf(5 * 60L, 15 * 60L, 4 * 3600L)) {
            val opens = leadOpensAt(target, lead)
            // As the resolver counted it before it shared this function.
            for (at in (opens - 2_500)..(opens + 2_500) step 7) {
                assertEquals("lead $lead at ${opens - at} ms before it opens", (target - at) / 1000 <= lead, at >= opens)
            }
        }
    }

    private fun resolveOnThursday(
        at: Date,
        courses: List<Course> = listOf(CourseChangeFixture.course()),
        assignments: List<Assignment> = emptyList(),
        changes: CourseChanges = CourseChanges.EMPTY,
    ) = LiveActivityResolver().resolve(
        courses = courses,
        assignments = assignments,
        skippedDates = emptyMap(),
        preferences = preferences,
        accentHex = 0,
        now = at,
        changes = changes,
        online = "Online",
    )

    @Test
    fun `a deadline the Live Update does not show changes nothing it shows`() {
        // Assignments off: the class that started at 09:10 still shows at 09:30, whatever fell
        // due at 09:29:55.
        preferences.showAssignment = false
        val now = thursdayAt("09:30")

        val shown = resolveOnThursday(now, assignments = listOf(dueAt("hidden", thursdayAt("09:29:55"))))

        assertEquals(LiveActivityScenario.IN_CLASS, shown?.scenario)
    }

    @Test
    fun `midnight is a boundary, when a class coming early today starts showing`() {
        // A change moves Thursday's class to 01:00, shown coming two hours ahead, so from midnight
        // on: a class tomorrow is not one to get ready for. A deadline shown until 23:50 on
        // Wednesday is the last thing before it.
        preferences.classPreparingLeadTimeSec = 2 * 3600
        val wednesdayNight = Date.from(CourseChangeFixture.at("23:50", CourseChangeFixture.thursday.minusDays(1)))
        val now = thursdayAt("00:00:05")

        val shown = resolveOnThursday(
            now,
            assignments = listOf(dueAt("yesterday", wednesdayNight)),
            changes = changes(row(1, "start", periods = morning, values = mapOf("start" to "01:00"))),
        )

        assertEquals("five seconds into the preparing window", LiveActivityScenario.CLASS_PREPARING, shown?.scenario)
    }

    @Test
    fun `a preparing window opens where the resolver rounds it, not on the nominal minute`() {
        // 08:10–09:00 and 09:10–10:00, five minutes ahead: at 09:04:59.500 the resolver already
        // counts 300 whole seconds to the class, so the window has been open half a second.
        preferences.classPreparingLeadTimeSec = 5 * 60
        val now = thursdayAt("09:04:59.500")

        val shown = resolveOnThursday(
            now,
            courses = listOf(
                CourseChangeFixture.course(listOf("1")),
                CourseChangeFixture.course(listOf("2")).copy(courseNo = "CC901", courseName = "Networks"),
            ),
        )

        assertEquals("half a second into the preparing window", LiveActivityScenario.CLASS_PREPARING, shown?.scenario)
    }

    @Test
    fun `a class is over once the cancelled later piece of its meeting begins`() {
        val changes = changes(row(1, "cancelled", periods = listOf("4")))

        val during = resolveThursday("10:30", changes)!!
        assertEquals("class-CC900-2", during.sourceId)
        assertEquals("its own piece ends at 11:10 (#905)", thursdayAt("11:10"), during.countdownTarget)
        assertNull(resolveThursday("11:30", changes))
        assertEquals("class-CC900-2", resolveThursday("11:30", CourseChanges.EMPTY)?.sourceId)
        val split = changes(row(2, "room", periods = listOf("4"), values = mapOf("room" to "TR-313")))
        val moved = resolveThursday("11:30", split)!!
        assertEquals("class-CC900-4", moved.sourceId)
        assertEquals("TR-313", moved.locationText)
        assertEquals(thursdayAt("11:10"), resolveThursday("10:30", split)?.countdownTarget)
    }

    @Test
    fun `a class whose first piece a change dropped ends with the rest of its meeting`() {
        val changes = changes(
            row(1, "start", periods = morning, values = mapOf("start" to "10:30")),
            row(2, "end", periods = morning, values = mapOf("end" to "11:00")),
            row(3, "room", periods = listOf("2"), values = mapOf("room" to "TR-313")),
        )

        val during = resolveThursday("10:45", changes)!!
        assertEquals(LiveActivityScenario.IN_CLASS, during.scenario)
        assertEquals("10:30\u202F–\u200911:00", during.subtitle)
        assertEquals("T4-501", during.locationText)
        assertEquals(thursdayAt("11:00"), during.countdownTarget)
        assertNull("#904", resolveThursday("11:30", changes))
    }

    @Test
    fun `the Live Update knows a room and a time the school changed, before and during the class`() {
        val changes = changes(
            row(1, "end", periods = morning, values = mapOf("end" to "11:30")),
            row(2, "room", periods = morning, values = mapOf("room" to "TR-313")),
        )
        listOf("09:00", "10:00").forEach { at ->
            val shown = resolveThursday(at, changes)!!
            assertEquals("TR-313", shown.locationText)
            assertTrue(at, shown.roomChanged && shown.timeChanged)
        }
    }

    /** openspec `course-change-assessments`, "Online class in pushes" and "Assessment in pushes". */
    @Test
    fun `the Live Update says a class is an assessment and shows an online class's room as online`() {
        val changes = changes(
            row(1, "assessment", periods = morning, values = mapOf("note_zh" to "期中考", "note_en" to "Midterm exam")),
            row(2, "online", periods = listOf("7", "8")),
        )

        val exam = resolveThursday("09:00", changes)!!
        assertEquals(LiveActivityScenario.CLASS_PREPARING, exam.scenario)
        assertTrue(exam.assessment)
        assertEquals("T4-501", exam.locationText)
        assertTrue(resolveThursday("10:00", changes)!!.assessment)
        val online = resolveThursday("15:00", changes)!!
        assertFalse(online.assessment)
        assertEquals("Online", online.locationText)
        assertTrue("held online is a changed room", online.roomChanged)
        assertFalse(exam.roomChanged || exam.timeChanged || online.timeChanged)
        assertFalse("without the feed", resolveThursday("10:00", CourseChanges.EMPTY)!!.assessment)
    }

    @Test
    fun `a cancelled assessment starts no Live Update`() {
        val changes = changes(
            row(1, "assessment", periods = morning, values = mapOf("note_zh" to "期中考", "note_en" to "Midterm exam")),
            row(2, "cancelled", periods = morning),
        )

        assertNull(resolveThursday("09:00", changes))
        assertNull(resolveThursday("10:00", changes))
    }

    @Test
    fun `a class is going on in its last minute and over at its end minute`() {
        assertEquals(LiveActivityScenario.IN_CLASS, resolveThursday("12:09", CourseChanges.EMPTY)?.scenario)
        assertNull(resolveThursday("12:10", CourseChanges.EMPTY))
    }

    @Test
    fun `a class the school ended early is over at its changed end minute`() {
        val changes = changes(row(1, "end", periods = morning, values = mapOf("end" to "11:45")))

        assertEquals(LiveActivityScenario.IN_CLASS, resolveThursday("11:44", changes)?.scenario)
        assertNull(resolveThursday("11:45", changes))
    }
}
