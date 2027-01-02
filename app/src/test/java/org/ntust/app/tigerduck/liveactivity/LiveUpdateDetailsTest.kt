package org.ntust.app.tigerduck.liveactivity

import org.robolectric.RuntimeEnvironment
import android.app.Application
import android.text.Spanned
import android.text.style.TtsSpan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class LiveUpdateDetailsTest {

    private fun snapshot(
        subtitle: String = "09:10\u202F–\u200910:00",
        locationText: String? = "TR-412",
        instructor: String? = "Debug Menu",
    ) = LiveActivitySnapshot(
        scenario = LiveActivityScenario.IN_CLASS,
        title = "Preview Course",
        subtitle = subtitle,
        locationText = locationText,
        instructor = instructor,
        countdownTarget = null,
        progress = null,
        accentHex = 0xF5A623,
        sourceId = "test",
    )

    @Test
    fun `room, instructor and time each get a line, in that order`() {
        assertEquals(
            listOf("TR-412", "Debug Menu", "09:10\u202F–\u200910:00"),
            LiveUpdateDetails.lines(snapshot()),
        )
    }

    @Test
    fun `no line carries an emoji`() {
        val emoji = Regex("[\\x{1F000}-\\x{1FAFF}\\x{2600}-\\x{27BF}]")
        LiveUpdateDetails.lines(snapshot()).forEach { line ->
            assertFalse("<$line> carries an emoji", emoji.containsMatchIn(line))
        }
    }

    @Test
    fun `missing fields are left out rather than shown blank`() {
        assertEquals(
            listOf("09:10\u202F–\u200910:00"),
            LiveUpdateDetails.lines(snapshot(locationText = null, instructor = null)),
        )
        assertEquals(
            emptyList<String>(),
            LiveUpdateDetails.lines(snapshot(subtitle = " ", locationText = null, instructor = null)),
        )
    }

    @Test
    fun `the subtitle can be left out for a card whose text already carries it`() {
        assertEquals(
            listOf("TR-412", "Debug Menu"),
            LiveUpdateDetails.lines(snapshot(), withSubtitle = false),
        )
    }

    @Test
    fun `a changed room or time has the arrows before it, which TalkBack leaves out`() {
        val (room, instructor, time) = LiveUpdateDetails.lines(snapshot().copy(roomChanged = true, timeChanged = true))

        assertEquals("⇄ TR-412", room.toString())
        assertEquals("Debug Menu", instructor)
        assertEquals("⇄ 09:10\u202F–\u200910:00", time.toString())
        val spoken = (room as Spanned).getSpans(0, room.length, TtsSpan::class.java).single()
        assertEquals("TR-412", spoken.args.getString(TtsSpan.ARG_TEXT))
    }

    @Test
    fun `only what changed is marked`() {
        assertEquals(
            listOf("⇄ TR-412", "Debug Menu", "09:10\u202F–\u200910:00"),
            LiveUpdateDetails.lines(snapshot().copy(roomChanged = true)).map { it.toString() },
        )
    }

    @Test
    fun `vivo's card, which shows no time of its own, names a time the school changed`() {
        val context = RuntimeEnvironment.getApplication()
        val usual = superXLine(snapshot(), context)
        assertFalse(usual, "09:10" in usual)

        assertEquals("$usual · ⇄ 09:10\u202F–\u200910:00", superXLine(snapshot().copy(timeChanged = true), context))
    }
}
