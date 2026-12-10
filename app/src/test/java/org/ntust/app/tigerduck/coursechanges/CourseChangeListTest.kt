package org.ntust.app.tigerduck.coursechanges

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ported from iOS `CourseChangeListTests`: which course numbers the course-change POST lists. */
class CourseChangeListTest {

    @Test
    fun `the list is sorted, upper case and without repeats, and leaves out free text`() {
        val list = CourseChangeList.of(
            "1151", own = listOf("MA1010001", "cs3001301", "My seminar", ""), classTables = listOf(listOf("CS3001301", "EE1010002"), listOf("??")),
        )

        assertEquals(listOf("CS3001301", "EE1010002", "MA1010001"), list.courses)
        assertEquals("1151", list.term)
    }

    @Test
    fun `past the limit the student's own courses come first, then each class table in order`() {
        val numbers = (0 until CourseChangeList.LIMIT + 10).map { "CS%07d".format(it) }
        val own = numbers.takeLast(5)
        val first = numbers.take(CourseChangeList.LIMIT - 5)
        val second = numbers.drop(CourseChangeList.LIMIT - 5).take(5)

        val list = CourseChangeList.of("1151", own, listOf(first, second))

        assertEquals(CourseChangeList.LIMIT, list.courses.size)
        assertEquals((own + first).toSet(), list.courses.toSet())
        assertEquals(list.courses.sorted(), list.courses)
    }

    @Test
    fun `the key follows the term and the courses, not their order`() {
        val list = CourseChangeList.of("1151", listOf("CS3001301", "MA1010001"), emptyList())

        assertEquals(list.key, CourseChangeList.of("1151", listOf("MA1010001"), listOf(listOf("CS3001301"))).key)
        assertNotEquals(list.key, CourseChangeList.of("1152", listOf("CS3001301", "MA1010001"), emptyList()).key)
        assertNotEquals(list.key, CourseChangeList.of("1151", listOf("CS3001301"), emptyList()).key)
        assertTrue(list.key.startsWith("1151|"))
    }

    /** As iOS's key: the term, a bar and the SHA-256 of the courses joined by commas, in lower-case hex. */
    @Test
    fun `the key is the term and the hash of the courses as iOS writes it`() {
        val list = CourseChangeList.of("1151", listOf("CS3001301", "MA1010001"), emptyList())

        val hash = java.security.MessageDigest.getInstance("SHA-256").digest("CS3001301,MA1010001".toByteArray())
            .joinToString("") { "%02x".format(it) }
        assertEquals("1151|$hash", list.key)
    }
}
