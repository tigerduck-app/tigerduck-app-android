package org.ntust.app.tigerduck.wear.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.wear.compose.material3.MaterialTheme
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.NextClassResolver
import org.ntust.app.tigerduck.shared.WatchClassChange
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.shared.clock.ClockOverride
import org.ntust.app.tigerduck.wear.ui.theme.WatchCardStyle
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.LocalDate

/** A Now & Next card, as the iPhone's `ClassCard`: its room first, or its name while it goes on. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en")
class ClassCardTest {

    @get:Rule
    val rule = createComposeRule()

    private val monday = LocalDate.of(2026, 11, 2)
    private val course = Course.fromSchedule("DB", "Databases", instructor = "Ada", classroom = "TR-412", schedule = mapOf(1 to listOf("3", "4")))

    @Before
    fun setUp() {
        rule.mainClock.autoAdvance = false
        // 11:15 Taipei, 55 minutes into the class.
        AppClock.setOverride(ClockOverride(Instant.parse("2026-11-02T03:15:00Z").toEpochMilli(), frozen = true, savedAtRealMillis = 0L))
    }

    @After
    fun tearDown() = AppClock.setOverride(null)

    private fun card(caption: String? = null, change: WatchClassChange? = null, room: String = "TR-412", countdownOn: LocalDate? = null) {
        rule.setContent {
            MaterialTheme {
                ClassCard(course, 10 * 60 + 20, 12 * 60 + 10, room, change, WatchCardStyle.Tint, caption, countdownOn)
            }
        }
        rule.waitForIdle()
    }

    private fun top(text: String) = rule.onNodeWithText(text).fetchSemanticsNode().boundsInRoot.top

    private val range = "10:20\u202F–\u200912:10"

    @Test
    fun `the class going on is led by its name, with its room, its range and the time left`() {
        card(countdownOn = monday)
        rule.onNodeWithText(range).assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("10:20 to 12:10")))
        assertTrue(top("Databases") < top("TR-412") && top("TR-412") < top("55:00"))
        rule.onNodeWithText("Ada", substring = true).assertDoesNotExist()
    }

    @Test
    fun `a class to come is led by its room, then its name and range, with no countdown`() {
        card(caption = "NEXT")
        assertTrue(top("NEXT") < top("TR-412") && top("TR-412") < top("Databases") && top("Databases") < top(range))
        rule.onNodeWithTag(COUNTDOWN_TAG).assertDoesNotExist()
    }

    @Test
    fun `one with no room goes by its name`() {
        card(room = "")
        assertTrue(top("Databases") < top(range))
    }

    @Test
    fun `an online class shows Online as a moved room`() {
        card(change = WatchClassChange(listOf("3", "4"), room = "Online"), room = "Online")
        rule.onNodeWithText("⇄ Online").assertExists()
    }

    @Test
    fun `a Today row has the room and the start, then the name, or the name and the start with no room`() {
        fun entry(of: Course) = NextClassResolver.todaysClasses(listOf(of), monday, 9 * 60).single()
        val roomless = Course.fromSchedule("AI", "Robotics", schedule = mapOf(1 to listOf("7", "8")))
        rule.setContent {
            MaterialTheme {
                Column {
                    TodayRow(entry(course), WatchCardStyle.Tint) {}
                    TodayRow(entry(roomless), WatchCardStyle.Tint) {}
                }
            }
        }
        rule.waitForIdle()
        rule.onNode(hasText("TR-412") and hasText("10:20") and hasText("Databases") and hasContentDescription("10:20 to 12:10")).assertExists()
        rule.onNode(hasText("Robotics") and hasText("14:20")).assertExists()
    }
}
