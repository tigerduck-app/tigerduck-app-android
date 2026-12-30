package org.ntust.app.tigerduck.ui.screen.classtable

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Which term the user's own class table shows, as iOS 4.2.6 (tigerduck-app#1200, #1202): the
 * backend calendar's current term, unless the user picked another. Course selection lists 115-2
 * while 115-1 is still in session in every case here.
 */
class ClassTableTermPickTest {

    @Test
    fun `an unpicked class table opens on the calendar's current term, not course selection's newest`() {
        assertEquals("1151", ClassTableTermPick.opening(pick = null, current = "1151", CATALOGUE))
        assertEquals("a pick still holds the table", "1142", ClassTableTermPick.opening(pick = "1142", current = "1151", CATALOGUE))
    }

    @Test
    fun `an unpicked class table moves on with the current term, and a pick holds it`() {
        assertNull("it shows the current term already", ClassTableTermPick.follow(pick = null, current = "1151", CATALOGUE, shown = "1151"))
        assertEquals("1152", ClassTableTermPick.follow(pick = null, current = "1152", CATALOGUE, shown = "1151"))
        assertNull(ClassTableTermPick.follow(pick = "1142", current = "1152", CATALOGUE, shown = "1142"))
    }

    @Test
    fun `a term picked on someone else's class table opens the user's own on the nearest it offers`() {
        val catalogue = listOf("1151", "1142")
        assertEquals("1142", ClassTableTermPick.opening(pick = "1141", current = "1151", catalogue))
        assertEquals("1142", ClassTableTermPick.follow(pick = "1141", current = "1151", catalogue, shown = "1151"))
        assertEquals("the catalogue then lists it", "1141", ClassTableTermPick.follow("1141", current = "1151", catalogue + "1141", shown = "1142"))
        assertEquals("the current term counts, listed or not", "1151", ClassTableTermPick.opening(pick = "1152", current = "1151", listOf("1142")))
    }

    @Test
    fun `a stored pick of the term the calendar says has begun is dropped on reload, so the table follows it into the next term`() {
        // 115-2 picked ahead of time; once the calendar says it has begun, the pick goes.
        val kept = ClassTableTermPick.stored("1152", confirmed = "1152")
        assertNull(kept)
        assertNull("the table already shows it", ClassTableTermPick.follow(kept, current = "1152", CATALOGUE, shown = "1152"))

        // So when 116-1 begins, the table moves on with the calendar.
        assertEquals("1161", ClassTableTermPick.follow(ClassTableTermPick.stored(kept, confirmed = "1161"), current = "1161", CATALOGUE, shown = "1152"))
    }

    @Test
    fun `a pick of another term than the begun one is kept`() {
        assertEquals("1152", ClassTableTermPick.stored("1152", confirmed = "1151"))
        assertEquals("1142", ClassTableTermPick.stored("1142", confirmed = "1151"))
        assertNull(ClassTableTermPick.stored(null, confirmed = "1151"))
    }

    @Test
    fun `a pick is kept while only the month estimate names the term, or every calendar term is still to come`() {
        // No begun term in the calendar ([CourseService.confirmedSemesterCode] null): the pick of
        // the term the estimate, or the earliest upcoming term, names stays.
        assertEquals("1151", ClassTableTermPick.stored("1151", confirmed = null))
        assertNull(ClassTableTermPick.follow(ClassTableTermPick.stored("1151", confirmed = null), current = "1152", CATALOGUE, shown = "1151"))
    }

    @Test
    fun `picking the term in session stores no pick, and picking another stores it`() {
        assertNull(ClassTableTermPick.stored("1151", confirmed = "1151"))
        assertEquals("1152", ClassTableTermPick.stored("1152", confirmed = "1151"))
    }

    @Test
    fun `the picker keeps course selection's terms, with a current or shown term it lacks sorted into place`() {
        assertEquals(listOf("1152", "1151", "1142"), ClassTableTermPick.options(listOf("1152", "1151", "1142"), current = "1151", shown = "1151"))
        assertEquals(listOf("1151", "1142", "1141"), ClassTableTermPick.options(listOf("1142", "1141"), current = "1151", shown = "1151"))
        assertEquals(listOf("1152", "1151", "1131"), ClassTableTermPick.options(listOf("1152", "1151"), current = "1151", shown = "1131"))
    }

    @Test
    fun `the calendar's current term stays in the picker while another term is picked, so the table can go back to it`() {
        // Course selection does not list 115-1; 114-2 is picked and fetched.
        assertEquals(listOf("1151", "1142", "1141"), ClassTableTermPick.options(listOf("1142", "1141"), current = "1151", shown = "1142"))
        assertEquals(listOf("1151", "1142", "1131"), ClassTableTermPick.options(listOf("1142"), current = "1151", shown = "1131"))
    }

    private companion object {
        val CATALOGUE = listOf("1161", "1152", "1151", "1142", "1141")
    }
}
