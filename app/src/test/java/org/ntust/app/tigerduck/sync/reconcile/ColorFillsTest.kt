package org.ntust.app.tigerduck.sync.reconcile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.data.MoodleColorBook
import org.ntust.app.tigerduck.data.model.MoodleColorState
import org.ntust.app.tigerduck.push.BackendSyncResult
import org.ntust.app.tigerduck.push.CourseOverrideResult
import org.ntust.app.tigerduck.push.ServerCourse
import org.ntust.app.tigerduck.shared.Course

/**
 * The rules of the automatic colors' fills, after the iPhone's `SyncRaceTests` and
 * `LateMoodleIdColorTests`: which colors go, their stamps, and a late Moodle id's move. Made-up courses.
 */
class ColorFillsTest {

    private fun row(term: String, no: String) = ServerCourse(courseNo = no, courseName = no, semester = term, moodleId = "$term$no")

    private fun color(term: String, no: String, hex: String?, hlc: Long?) =
        CourseOverrideResult("$term$no", no, hex, semester = term, courseKey = "client:$term:$no", colorHexHlc = hlc)

    private fun snapshot(
        overrides: List<CourseOverrideResult> = emptyList(),
        rows: List<ServerCourse> = listOf(row("1151", "CS1"), row("1151", "CS2"), row("1142", "CS3")),
    ) = BackendSyncResult(
        ignoredIds = emptySet(), courseOverrides = overrides, serverCourseNos = rows.mapTo(mutableSetOf()) { it.courseNo }, serverCourses = rows,
        currentRevision = 1, coursesResetHlc = RESET - 5_000_000, termResets = mapOf("1151" to RESET),
    )

    private fun fills(
        shown: Map<String, String>,
        server: BackendSyncResult = snapshot(),
        held: Set<String> = emptySet(),
    ) = server.colorFills(server.courseColors(), { _, no -> shown[no] }, { color -> color.isHeld { it in held } }).associateBy { it.courseNo }

    @Test
    fun `an automatic color goes stamped just after the term's latest reset, the same on every device, and one the backend holds is not sent`() {
        val here = fills(mapOf("CS1" to RED, "CS2" to TEAL, "CS3" to "#F7DC6F"))
        val there = fills(mapOf("CS1" to TEAL, "CS2" to RED, "CS3" to "#9B59B6"))

        assertEquals(ColorFill("1151", "CS1", RED, RESET + 1_000), here["CS1"])
        assertEquals("client:1151:CS1", here.getValue("CS1").courseKey)
        assertEquals("another term's last reset is the full one", RESET - 4_999_000, here.getValue("CS3").hlc)
        assertEquals(here.mapValues { it.value.hlc }, there.mapValues { it.value.hlc })
        assertEquals(setOf("CS1"), fills(mapOf("CS1" to RED, "CS3" to TEAL), held = setOf("course_overrides/client:1142:CS3/color_hex")).keys)

        val onServer = snapshot(listOf(color("1151", "CS1", TEAL, RESET + 9_000_000), color("1151", "CS2", null, RESET + 2_000)))
        assertEquals("held alike, and cleared since the fill's time", emptySet<String>(), fills(mapOf("CS1" to TEAL, "CS2" to RED), onServer).keys)
        assertEquals("one moved off a duplicate goes just after the backend's", RESET + 9_001_000, fills(mapOf("CS1" to RED), onServer).getValue("CS1").hlc)
    }

    @Test
    fun `with no reset a fill is as old as one can be`() {
        val server = snapshot().copy(coursesResetHlc = null, termResets = null)

        assertEquals(1_000L, fills(mapOf("CS1" to RED), server).getValue("CS1").hlc)
    }

    @Test
    fun `a course the school dropped, withdrawn from or not, and one the backend has no row of are not filled`() {
        val server = snapshot(
            rows = listOf(row("1151", "CS1").copy(enrollmentStatus = "dropped"), row("1151", "CS2").copy(enrollmentStatus = "dropped", withdrawn = true)),
        )

        assertEquals(emptySet<String>(), fills(mapOf("CS1" to RED, "CS2" to TEAL, "CS9" to TEAL), server).keys)
    }

    // ---- a late Moodle id ----

    private fun course(no: String, hex: String? = null) = Course(courseNo = no, courseName = no, moodleIdNumber = "1151$no", customColorHex = hex)

    private fun book() = MoodleColorBook().apply { load(saved = null, legacyIdents = emptySet()) }

    private fun MoodleColorBook.shows(course: Course): String? = pinOf(course) ?: colorsFor(listOf(course))[course.courseNo]?.let(MoodleColorBook::formatHex)

    private fun late(override: CourseOverrideResult?, moved: Map<String, String>): LateColors {
        val server = snapshot(listOfNotNull(override))
        return server.lateColors(server.courseColors(), moved) { "${it.term}${it.courseNo}" }
    }

    @Test
    fun `a fill that came back ends no wait, so the Moodle id moves the course off it`() {
        val book = book()
        book.reconcile(listOf(course("CS1")))
        book.noteFilled(mapOf("1151CS1" to RED))
        book.reconcile(listOf(course("CS1", RED)))
        assertEquals(RED, book.shows(course("CS1", RED)))
        assertTrue("no pick of the student's", !book.isPicked(course("CS1", RED)))

        book.setIds(mapOf("1151CS1" to 4127))

        assertTrue(book.reconcile(listOf(course("CS1", RED))))
        assertEquals(MOODLE, book.shows(course("CS1", RED)))
        assertEquals(mapOf("1151CS1" to MOODLE), book.late())
        // The course list read again before the move is stored still holds the old color.
        assertEquals(MOODLE, book.withColors(listOf(course("CS1", RED))).single().customColorHex)
    }

    @Test
    fun `a color chosen elsewhere or picked here ends the wait`() {
        for (end in listOf<(MoodleColorBook) -> Unit>({ it.settle(setOf("1151CS1")) }, { it.reconcile(listOf(course("CS1", TEAL))) })) {
            val book = book()
            book.reconcile(listOf(course("CS1")))
            book.noteFilled(mapOf("1151CS1" to RED))
            end(book)

            book.setIds(mapOf("1151CS1" to 4127))
            book.reconcile(listOf(course("CS1", TEAL)))

            assertEquals(TEAL, book.shows(course("CS1", TEAL)))
            assertEquals(emptyMap<String, String>(), book.late())
        }
    }

    /** A list on a screen still holds the color before, which was as automatic. */
    @Test
    fun `another device's automatic color ends no wait, nor does a list from before it`() {
        val book = book()
        book.reconcile(listOf(course("CS1")))
        book.noteFilled(mapOf("1151CS1" to RED))
        book.noteFilled(mapOf("1151CS1" to TEAL))
        book.reconcile(listOf(course("CS1", RED)))
        book.reconcile(listOf(course("CS1", TEAL)))

        book.setIds(mapOf("1151CS1" to 4127))
        book.reconcile(listOf(course("CS1", TEAL)))

        for (hex in listOf(RED, TEAL)) assertEquals(MOODLE, book.shows(course("CS1", hex)))
        assertEquals("a pick shows", "#123456", book.shows(course("CS1", "#123456")))
    }

    @Test
    fun `the color a course was moved off, picked again, shows again`() {
        val book = book()
        book.reconcile(listOf(course("CS1")))
        book.noteFilled(mapOf("1151CS1" to RED))
        book.setIds(mapOf("1151CS1" to 4127))
        book.reconcile(listOf(course("CS1", RED)))

        book.settle(setOf("1151CS1"))

        assertEquals(RED, book.shows(course("CS1", RED)))
    }

    @Test
    fun `a move stays unsent over a restart, goes over the backend's automatic color and under any pick`() {
        var kept: MoodleColorState? = null
        val before = book()
        before.persistWith { kept = it }
        before.reconcile(listOf(course("CS1")))
        before.setIds(mapOf("1151CS1" to 4127))
        before.reconcile(listOf(course("CS1")))
        val moved = MoodleColorBook().apply { load(kept, emptySet()) }.late()
        assertEquals(mapOf("1151CS1" to MOODLE), moved)

        val automatic = color("1151", "CS1", RED, RESET + 1_000)
        assertEquals(listOf("CS1"), late(automatic, moved).holding.map { it.courseNo })
        assertEquals(RESET + 2_000, fills(mapOf("CS1" to MOODLE), snapshot(listOf(automatic))).getValue("CS1").hlc)
        assertEquals("nothing there yet", emptySet<String>(), late(null, moved).sent)
        assertEquals("a pick", setOf("1151CS1"), late(color("1151", "CS1", "#123456", RESET + 60_000_000), moved).sent)
        val landed = late(color("1151", "CS1", MOODLE, RESET + 2_000), moved)
        assertEquals("landed", setOf("1151CS1") to 0, landed.sent to landed.holding.size)
    }

    @Test
    fun `only a color stamped after a fill was chosen`() {
        val server = snapshot(listOf(color("1151", "CS1", RED, RESET + 1_000), color("1151", "CS2", RED, RESET + 60_000_000)))

        assertEquals(listOf("CS2"), server.chosenColors(server.courseColors()) { false }.map { it.courseNo })
        assertEquals(0, server.chosenColors(server.courseColors()) { true }.size)
        // One filled over a color the backend had reads as chosen, on the iPhone too (`colorChoices`): the devices must agree.
        val refilled = snapshot(listOf(color("1151", "CS1", RED, RESET + 2_000)))
        assertEquals(listOf("CS1"), refilled.chosenColors(refilled.courseColors()) { false }.map { it.courseNo })
    }

    private companion object {
        const val RESET = 1_790_000_000_000_000L
        const val RED = "#FF6B6B"
        const val TEAL = "#4ECDC4"

        // Moodle course 4127's color, made readable.
        const val MOODLE = "#AF8C4C"
    }
}
