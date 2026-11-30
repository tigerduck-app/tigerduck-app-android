package org.ntust.app.tigerduck.shared.timeline

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture.changes
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture.course
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture.row
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture.slots
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture.thursday
import java.util.Locale

/**
 * The note the school gives a cancelled class, as 錄影授課 for a lecture replaced by a recording
 * (tigerduck-app-android#819), and how a cancellation reads with it and without it.
 */
class CancelledNoteTest {

    private val morning = listOf("2", "3", "4")
    private val recorded = mapOf("note_zh" to "錄影授課", "note_en" to "Recorded lecture")

    private fun meeting(vararg rows: JSONObject): ClassSlot =
        CourseMeetings.meeting(course(), morning, thursday, changes(*rows))!!

    @Test
    fun `a cancelled class's note reads in the app's language, after the cancellation`() {
        val cancelled = meeting(row(1, "cancelled", periods = morning, values = recorded))

        for (locale in listOf(Locale.TRADITIONAL_CHINESE, Locale.SIMPLIFIED_CHINESE, Locale.forLanguageTag("zh-Hant-TW"))) {
            assertEquals(locale.toLanguageTag(), "錄影授課", cancelled.cancelledNote(locale))
            assertEquals(locale.toLanguageTag(), "停課 · 錄影授課", cancelled.cancelledText("停課", locale))
        }
        assertEquals("Recorded lecture", cancelled.cancelledNote(Locale.ENGLISH))
        assertEquals("Recorded lecture", cancelled.cancelledNote(Locale.JAPANESE))
        assertEquals("Cancelled · Recorded lecture", cancelled.cancelledText("Cancelled", Locale.ENGLISH))
    }

    @Test
    fun `a Chinese note stands in for a missing English one`() {
        val cancelled = meeting(row(1, "cancelled", values = mapOf("note_zh" to "錄影授課")))

        assertEquals("錄影授課", cancelled.cancelledNote(Locale.ENGLISH))
    }

    @Test
    fun `a cancellation without a note, or with a blank one, reads as it always has`() {
        val noNotes = listOf(emptyMap(), mapOf("note_zh" to "", "note_en" to ""), mapOf("note_zh" to " ", "note_en" to "  "))
        for (values in noNotes) {
            val cancelled = meeting(row(1, "cancelled", values = values))
            assertTrue(cancelled.isCancelled)
            for (locale in listOf(Locale.TRADITIONAL_CHINESE, Locale.ENGLISH)) {
                assertNull("$values $locale", cancelled.cancelledNote(locale))
                assertEquals("$values $locale", "停課", cancelled.cancelledText("停課", locale))
            }
        }
        // An English UI with only a Chinese note blanked out in English shows none, as other notes do.
        assertNull(meeting(row(1, "cancelled", values = mapOf("note_zh" to "錄影授課", "note_en" to ""))).cancelledNote(Locale.ENGLISH))
    }

    @Test
    fun `a held class has no cancelled note, whatever its other notes`() {
        val held = meeting(
            row(1, "note", values = mapOf("note_zh" to "帶筆電", "note_en" to "Bring a laptop")),
            row(2, "online", values = mapOf("note_zh" to "請自行學習", "note_en" to "Self study")),
        )

        assertFalse(held.isCancelled)
        assertNull(held.cancelledNote(Locale.ENGLISH))
        assertEquals("Cancelled", held.cancelledText("Cancelled", Locale.ENGLISH))
    }

    @Test
    fun `a meeting cancelled in part stands, and the cancelled class carries the note`() {
        val partly = changes(row(1, "cancelled", periods = listOf("4"), values = recorded))
        val merged = CourseMeetings.meeting(course(), morning, thursday, partly)!!

        assertFalse(merged.isCancelled)
        assertNull(merged.cancelledNote(Locale.ENGLISH))
        assertEquals("Recorded lecture", slots(partly).single { it.isCancelled }.cancelledNote(Locale.ENGLISH))
    }

    @Test
    fun `of two cancellations the newest with a note gives it`() {
        assertEquals("Recorded lecture", meeting(row(1, "cancelled", values = recorded), row(2, "cancelled")).cancelledNote(Locale.ENGLISH))
        val both = meeting(
            row(1, "cancelled", values = recorded),
            row(2, "cancelled", values = mapOf("note_zh" to "教師請假", "note_en" to "Teacher on leave")),
        )
        assertEquals("Teacher on leave", both.cancelledNote(Locale.ENGLISH))
    }
}
