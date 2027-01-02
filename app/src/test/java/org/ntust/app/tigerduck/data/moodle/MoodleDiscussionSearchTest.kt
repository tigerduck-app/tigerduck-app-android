package org.ntust.app.tigerduck.data.moodle

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A search of a forum's loaded discussions, as the iPhone's. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MoodleDiscussionSearchTest {
    private val midterm = testDiscussion(1).copy(title = "Midterm éxam room", preview = "Bring your ID", authorName = "M10815001 @ 王小明")
    private val homework = testDiscussion(2).copy(title = "作業三", preview = "See Chapter 4", authorName = null)
    private val all = listOf(midterm, homework)

    private fun found(query: String) = MoodleDiscussionSearch.matching(query, all).map { it.id }

    @Test
    fun `a discussion is found by its title, its text or its author, case and accents aside`() {
        assertEquals(listOf(1), found("EXAM"))
        assertEquals(listOf(2), found("chapter 4"))
        assertEquals(listOf(1), found("小明"))
        assertEquals(listOf(2), found(" 作業 "))
    }

    @Test
    fun `an author is found by the name shown, not the student ID behind it`() {
        assertEquals(emptyList<Int>(), found("M10815001"))
    }

    @Test
    fun `a blank query keeps every one in order, and one nothing holds finds none`() {
        assertEquals(listOf(1, 2), found("  "))
        assertEquals(emptyList<Int>(), found("quiz"))
    }
}
