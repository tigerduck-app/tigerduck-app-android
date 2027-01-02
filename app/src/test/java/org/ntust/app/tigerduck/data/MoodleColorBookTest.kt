package org.ntust.app.tigerduck.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.data.model.MoodleColorState
import org.ntust.app.tigerduck.shared.Course

/**
 * Moodle's default course colors (tigerduck-app/tigerduck-app-android#638, after
 * tigerduck-app/tigerduck-app#928): the ten colors made readable, which course takes one, and
 * the wait of a course whose Moodle id is not known yet. Hand-made courses and ids throughout.
 */
class MoodleColorBookTest {

    private val ALL = listOf(
        course("CS1"), course("CS2"), course("CS3"), course("CS4"), course("CS5", moodle = false),
    )

    private val ids = mapOf("1151CS1" to 4127, "1151CS2" to 5337, "1151CS3" to 902)

    private fun course(no: String, moodle: Boolean = true, pick: String? = null) = Course(
        courseNo = no,
        courseName = no,
        moodleIdNumber = if (moodle) "1151$no" else null,
        customColorHex = pick,
    )

    private fun book(
        saved: MoodleColorState? = null,
        legacy: Set<String> = emptySet(),
        known: Map<String, Int> = ids,
        upgradeTerm: String? = null,
    ) = MoodleColorBook().apply {
        setIds(known)
        load(saved, legacy, upgradeTerm)
    }

    @Test
    fun `the ten colors come out readable on both cards, pinned to the iPhone app's values`() {
        assertEquals(
            listOf(0x569E9E, 0x5E96CF, 0x8F88E0, 0x8F9395, 0x00A685, 0x0984E3, 0x8B9498, 0xAF8C4C, 0xE16C96, 0x6C5CE7),
            MoodleColorBook.READABLE,
        )
    }

    @Test
    fun `each color has a dark variant, darkened as the preset palette's are`() {
        assertEquals(
            listOf(0x375F5F, 0x3D5C7C, 0x595586, 0x565859, 0x076451, 0x0F5388, 0x54595B, 0x695532, 0x87465D, 0x463D8B),
            MoodleColorBook.READABLE.map { MoodleColorBook.darkFor(it) },
        )
        // The preset palette's rule: the same hue, saturation at about 0.93 and value at 0.6.
        MoodleColorBook.READABLE.forEach { light ->
            val dark = checkNotNull(MoodleColorBook.darkFor(light))
            val (h1, _, v1) = hsv(light)
            val (h2, _, v2) = hsv(dark)
            assertEquals("hue of ${light.toString(16)}", h1, h2, 0.02f)
            assertEquals("value of ${light.toString(16)}", v1 * 0.6f, v2, 0.01f)
        }
        assertEquals(null, MoodleColorBook.darkFor(0xFF6B6B))
    }

    private fun hsv(rgb: Int): FloatArray = FloatArray(3).also {
        java.awt.Color.RGBtoHSB((rgb shr 16) and 0xFF, (rgb shr 8) and 0xFF, rgb and 0xFF, it)
    }

    @Test
    fun `a course id picks the color by its last digit`() {
        assertEquals(0xAF8C4C, MoodleColorBook.forCourseId(4127))
        assertEquals(0x569E9E, MoodleColorBook.forCourseId(90))
        assertEquals(0x569E9E, MoodleColorBook.forCourseId(0))
    }

    @Test
    fun `a new course with a Moodle id takes the color Moodle draws it in`() {
        val book = book()

        assertTrue(book.reconcile(listOf(course("CS1"))))

        assertEquals(mapOf("CS1" to 0xAF8C4C), book.colorsFor(ALL))
    }

    @Test
    fun `a course Moodle does not list takes one of the ten by its number, as the iPhone app does`() {
        // The iPhone's moodleCourseColors[fnv1a(courseNo) % 10], worked out apart from this code.
        val byNumber = mapOf(
            "CS5" to 0xE16C96, "CS6" to 0x6C5CE7, "CS7" to 0x569E9E,
            "CS1010001" to 0x00A685, "GE3610301" to 0xAF8C4C, "3CS3003302" to 0x5E96CF,
            // As it is kept: not trimmed, and over Unicode scalars.
            " CS1010001" to 0x8F88E0, "課" to 0x8F9395,
        )

        assertEquals(byNumber, byNumber.mapValues { (no, _) -> MoodleColorBook.forCourseNo(no) })
    }

    @Test
    fun `the device a course was added on and one it synced to show one color`() {
        val here = book().apply { reconcile(listOf(course("CS5", moodle = false).copy(isManual = true)), "1151") }
        val synced = book().apply { reconcile(listOf(course("CS5").copy(isManual = true)), "1151") }

        assertEquals(mapOf("CS5" to 0xE16C96), here.colorsFor(ALL))
        assertEquals(mapOf("CS5" to 0xE16C96), synced.colorsFor(listOf(course("CS5"))))
    }

    @Test
    fun `a course added by hand takes its Moodle color by its term and number, now or once Moodle lists it`() {
        val added = listOf(course("CS1", moodle = false).copy(isManual = true))
        val listed = book().apply { reconcile(added, "1151") }
        assertEquals(mapOf("CS1" to 0xAF8C4C), listed.colorsFor(added))

        val late = book(known = emptyMap()).apply { reconcile(added, "1151") }
        assertEquals(mapOf("CS1" to 0x8F88E0), late.colorsFor(added))
        late.setIds(ids)
        assertFalse("another term's id is not its", late.reconcile(added, "1142"))
        assertTrue(late.reconcile(added, "1151"))
        assertEquals(mapOf("CS1" to 0xAF8C4C), late.colorsFor(added))
        assertEquals(mapOf("CS1" to "#AF8C4C"), late.late())
    }

    private val byHand = course("CS1", moodle = false).copy(isManual = true)

    /** [byHand] given its number's color, which the backend was sent and gave back, in a book that says what it keeps. */
    private fun filledByHand(term: String, keeps: (MoodleColorState) -> Unit = {}): Pair<MoodleColorBook, Course> {
        val book = book(known = emptyMap()).apply { persistWith(keeps) }
        book.reconcile(listOf(byHand), term)
        book.noteFilled(mapOf("CS1" to "#8F88E0"))
        return book to byHand.copy(customColorHex = "#8F88E0")
    }

    @Test
    fun `a course added by hand moves whether its Moodle id or its idnumber comes first, and leaves nothing under its number`() {
        for (term in listOf("1151", "1101")) for (idFirst in listOf(true, false)) {
            lateinit var kept: MoodleColorState
            val (book, back) = filledByHand(term) { kept = it }
            val listed = back.copy(moodleIdNumber = "${term}CS1")
            if (!idFirst) book.reconcile(listOf(listed), term)
            book.setIds(mapOf("${term}CS1" to 4127))
            // One fetch: the ids are saved over the list as it was, then the idnumber is on the course.
            if (idFirst) assertTrue(book.reconcile(listOf(back), term))
            book.reconcile(listOf(listed))
            book.forgetNumbers(listOf(listed))

            val case = "$term, id first $idFirst"
            assertEquals(case, mapOf("CS1" to 0xAF8C4C), book.colorsFor(listOf(listed)))
            assertEquals("the old color shows nowhere: $case", null, book.pinOf(listed))
            assertFalse(case, book.isPicked(listed))
            assertEquals("and the move is sent: $case", mapOf("${term}CS1" to "#AF8C4C"), book.late())
            assertEquals(case, listOf("${term}CS1"), kept.known)
        }
    }

    @Test
    fun `a course added by hand whose move the backend holds already is no pick once it has its idnumber`() {
        val (book, back) = filledByHand("1151")
        book.setIds(ids)
        book.reconcile(listOf(back), "1151")
        book.settle(setOf("CS1"))
        val moved = course("CS1", pick = "#AF8C4C")

        book.reconcile(listOf(moved))
        book.forgetNumbers(listOf(moved))

        assertFalse(book.isPicked(moved))
        assertEquals(emptyMap<String, String>(), book.late())
    }

    @Test
    fun `a pick on a course added by hand stays one once it has its idnumber`() {
        val (book, _) = filledByHand("1151")
        book.settle(setOf("CS1"))
        book.setIds(ids)
        book.reconcile(listOf(byHand.copy(customColorHex = "#123456")), "1151")
        val listed = course("CS1", pick = "#123456")

        assertFalse(book.reconcile(listOf(listed)))

        assertTrue(book.isPicked(listed))
        assertEquals("#123456", book.pinOf(listed))
    }

    @Test
    fun `a course added by hand still waits and keeps its color once another term lists its number`() {
        val (book, back) = filledByHand("1142")

        book.reconcile(listOf(course("CS1")))
        book.forgetNumbers(listOf(back, course("CS1")))

        assertEquals(mapOf("CS1" to 0x8F88E0), book.colorsFor(listOf(back)))
        assertFalse(book.isPicked(back))
        book.setIds(mapOf("1142CS1" to 4127))
        assertTrue(book.reconcile(listOf(back), "1142"))
        assertEquals(mapOf("CS1" to 0xAF8C4C), book.colorsFor(listOf(back)))
    }

    @Test
    fun `a past term's course added by hand keeps its move when the number is another term's course too`() {
        val (book, back) = filledByHand("1142")
        book.setIds(mapOf("1142CS1" to 4127, "1151CS1" to 5339))
        book.reconcile(listOf(back), "1142")

        book.reconcile(listOf(course("CS1")))

        assertEquals(mapOf("CS1" to MoodleColorBook.forCourseId(5339)), book.colorsFor(listOf(course("CS1"))))
        assertEquals(mapOf("CS1" to 0xAF8C4C), book.colorsFor(listOf(back)))
        assertEquals(mapOf("CS1" to "#AF8C4C"), book.late())
    }

    /** The iPhone keys its colors by course number alone: `ensureAssignments` colors only a number with none. */
    @Test
    fun `a number added by hand in two terms keeps the color it took first, as on the iPhone`() {
        val book = book(known = mapOf("1151CS1" to 4127, "1152CS1" to 5339))
        val added = listOf(course("CS1", moodle = false).copy(isManual = true))

        book.reconcile(added, "1151")

        assertFalse(book.reconcile(added, "1152"))
        assertFalse(book.reconcile(added, "1151"))
        assertEquals(mapOf("CS1" to 0xAF8C4C), book.colorsFor(added))
    }

    @Test
    fun `a course added by hand after an upgrade is new, whatever its term`() {
        val book = book(saved = null, legacy = setOf("1151CS1"), upgradeTerm = "1151")
        val added = course("CS5", moodle = false).copy(isManual = true)

        book.reconcile(listOf(course("CS1"), added), "1151")

        assertEquals(mapOf("CS5" to 0xE16C96), book.colorsFor(ALL))
    }

    @Test
    fun `a course an older build left waiting keeps its color until Moodle lists it`() {
        val book = book(saved = MoodleColorState(known = listOf("1151CS1"), awaiting = listOf("1151CS1")), known = emptyMap())

        assertFalse(book.reconcile(listOf(course("CS1"))))
        assertTrue(book.colorsFor(ALL).isEmpty())

        book.setIds(ids)
        assertTrue(book.reconcile(listOf(course("CS1"))))
        assertEquals(mapOf("CS1" to 0xAF8C4C), book.colorsFor(ALL))
    }

    @Test
    fun `a color by number that came back from the backend is no pick and ends no wait`() {
        val book = book(known = emptyMap())
        book.reconcile(listOf(course("CS1")))
        book.noteFilled(mapOf("1151CS1" to "#8F88E0"))
        val back = course("CS1", pick = "#8F88E0")

        book.reconcile(listOf(back))
        assertFalse(book.isPicked(back))
        book.setIds(ids)

        assertTrue(book.reconcile(listOf(back)))
        assertEquals("the old one shows nowhere", null, book.pinOf(back))
    }

    @Test
    fun `a new course with no Moodle id takes its number's color and waits`() {
        val saved = mutableListOf<MoodleColorState>()
        val book = book().apply { persistWith { saved += it } }

        assertTrue(book.reconcile(listOf(course("CS4"), course("CS5", moodle = false))))

        assertEquals(mapOf("CS4" to 0xAF8C4C, "CS5" to 0xE16C96), book.colorsFor(ALL))
        assertEquals(listOf("1151CS4", "CS5"), saved.last().awaiting)
    }

    @Test
    fun `a waiting course moves to its Moodle color when the id arrives, and stays there`() {
        val book = book(known = emptyMap())
        val courses = listOf(course("CS1"))
        book.reconcile(courses)
        assertEquals(mapOf("CS1" to 0x8F88E0), book.colorsFor(ALL))

        book.setIds(ids)

        assertTrue(book.reconcile(courses))
        assertEquals(mapOf("CS1" to 0xAF8C4C), book.colorsFor(ALL))
        assertFalse(book.reconcile(courses))
        book.setIds(emptyMap())
        book.reconcile(courses)
        assertEquals(mapOf("CS1" to 0xAF8C4C), book.colorsFor(ALL))
    }

    @Test
    fun `a pick, even of the same color, ends the wait`() {
        val book = book(known = emptyMap())
        book.reconcile(listOf(course("CS1")))

        book.reconcile(listOf(course("CS1", pick = "#AF8C4C")))
        book.setIds(ids)

        assertFalse(book.reconcile(listOf(course("CS1", pick = "#AF8C4C"))))
        assertEquals("#AF8C4C", book.pinOf(course("CS1", pick = "#AF8C4C")))
    }

    @Test
    fun `a color pulled for a waiting course ends the wait too`() {
        val book = book(known = emptyMap())
        book.reconcile(listOf(course("CS1")))

        book.reconcile(listOf(course("CS1", pick = "#123456")))
        book.setIds(ids)

        assertFalse(book.reconcile(listOf(course("CS1", pick = "#123456"))))
        assertTrue(book.isPicked(course("CS1", pick = "#123456")))
    }

    @Test
    fun `a course colored before this existed never moves, whatever the ids say`() {
        val book = book(saved = null, legacy = setOf("1151CS1", "1151CS3"))

        assertFalse(book.reconcile(listOf(course("CS1"), course("CS3"))))

        assertTrue(book.colorsFor(ALL).isEmpty())
    }

    @Test
    fun `an upgrade keeps old courses and gives a course added later its Moodle color`() {
        val book = book(saved = null, legacy = setOf("1151CS1"))

        book.reconcile(listOf(course("CS1"), course("CS2")))

        assertEquals(mapOf("CS2" to MoodleColorBook.forCourseId(5337)), book.colorsFor(ALL))
    }

    @Test
    fun `nothing is given before the book is loaded`() {
        val book = MoodleColorBook().apply { setIds(ids) }

        assertFalse(book.reconcile(listOf(course("CS1"))))
        assertTrue(book.colorsFor(ALL).isEmpty())
    }

    @Test
    fun `a reset gives the Moodle color to each course with an id and ends every wait`() {
        val saved = mutableListOf<MoodleColorState>()
        val book = book(known = emptyMap()).apply { persistWith { saved += it } }
        val courses = listOf(course("CS1"), course("CS5", moodle = false))
        book.reconcile(courses)
        book.setIds(ids)

        val fresh = book.reset(courses)

        assertEquals(mapOf("CS1" to 0xAF8C4C, "CS5" to 0xE16C96), fresh)
        assertTrue(saved.last().awaiting.orEmpty().isEmpty())
    }

    @Test
    fun `two courses whose ids end alike share the color, and the book keeps both`() {
        val book = book(known = mapOf("1151CS1" to 4127, "1151CS2" to 17))

        book.reconcile(listOf(course("CS1"), course("CS2")))

        assertEquals(mapOf("CS1" to 0xAF8C4C, "CS2" to 0xAF8C4C), book.colorsFor(ALL))
    }

    @Test
    fun `a sign-out forgets every course`() {
        val book = book()
        book.reconcile(listOf(course("CS1")))

        book.clear()
        book.setIds(ids)

        assertTrue(book.colorsFor(ALL).isEmpty())
        // The next account's course of the same number is new to the book.
        assertTrue(book.reconcile(listOf(course("CS1"))))
    }

    @Test
    fun `a course number back in another term with another Moodle id is a different course`() {
        val book = book(known = mapOf("1151CS1" to 4127, "1152CS1" to 5339))
        val fall = Course(courseNo = "CS1", courseName = "CS1", moodleIdNumber = "1151CS1")
        val spring = Course(courseNo = "CS1", courseName = "CS1", moodleIdNumber = "1152CS1")

        book.reconcile(listOf(fall))
        book.reconcile(listOf(spring))

        assertEquals(mapOf("CS1" to MoodleColorBook.forCourseId(4127)), book.colorsFor(listOf(fall)))
        assertEquals(mapOf("CS1" to MoodleColorBook.forCourseId(5339)), book.colorsFor(listOf(spring)))
    }

    @Test
    fun `a legacy course is legacy in its own term only`() {
        val book = book(saved = null, legacy = setOf(MoodleColorBook.identOf(course("CS1"))))
        val spring = Course(courseNo = "CS1", courseName = "CS1", moodleIdNumber = "1152CS1")
        book.setIds(mapOf("1152CS1" to 5339))

        book.reconcile(listOf(course("CS1"), spring))

        assertEquals(mapOf("CS1" to MoodleColorBook.forCourseId(5339)), book.colorsFor(listOf(spring)))
        assertTrue(book.colorsFor(listOf(course("CS1"))).isEmpty())
    }

    @Test
    fun `an upgrade keeps every course of its term and the earlier ones, and only a later term's are new`() {
        val book = book(saved = null, legacy = emptySet(), upgradeTerm = "1151", known = ids + mapOf("1152CS3" to 902, "1142CS4" to 17))
        val spring = Course(courseNo = "CS3", courseName = "CS3", moodleIdNumber = "1152CS3")
        val past = Course(courseNo = "CS4", courseName = "CS4", moodleIdNumber = "1142CS4")

        // A past term rebuilt later is existing too, as is a course with no idnumber to name a term.
        assertTrue(book.reconcile(listOf(course("CS1"), course("CS2"), past, course("CS5", moodle = false), spring)))

        assertEquals(setOf("CS3"), book.colorsFor(listOf(course("CS1"), course("CS2"), past, spring)).keys)
    }

    @Test
    fun `a new course takes the color of the numeric id on it when the id map lacks it`() {
        val book = book(known = emptyMap())
        val numeric = course("CS3").copy(moodleNumericCourseId = 902)

        assertTrue(book.reconcile(listOf(numeric)))

        assertEquals(mapOf("CS3" to MoodleColorBook.forCourseId(902)), book.colorsFor(listOf(numeric)))
    }

    @Test
    fun `a reset keeps the Moodle color the book remembers or the id on the course, with no id map`() {
        val book = book()
        val remembered = course("CS1")
        book.reconcile(listOf(remembered))
        book.setIds(emptyMap())
        val numeric = course("CS3").copy(moodleNumericCourseId = 902)
        val neither = course("CS5", moodle = false)

        val fresh = book.reset(listOf(remembered, numeric, neither))

        assertEquals(mapOf("CS1" to 0xAF8C4C, "CS3" to MoodleColorBook.forCourseId(902), "CS5" to 0xE16C96), fresh)
    }

    @Test
    fun `the watch is sent the color of a course with no pick, and a pick is left alone`() {
        val book = book()
        val courses = listOf(course("CS1"), course("CS2", pick = "#123456"), course("CS5", moodle = false))
        book.reconcile(courses)

        val sent = book.withColors(courses)

        assertEquals(listOf("#AF8C4C", "#123456", "#E16C96"), sent.map { it.customColorHex })
    }

    @Test
    fun `a state saved without a field reads back, as one from an older build would`() {
        val book = book(saved = MoodleColorState(known = listOf("1151CS1")))

        assertFalse(book.reconcile(listOf(course("CS1"))))
        assertTrue(book.colorsFor(ALL).isEmpty())
    }
}
