package org.ntust.app.tigerduck.ui.screen.classtable

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dagger.hilt.internal.GeneratedComponent
import dagger.hilt.internal.GeneratedComponentManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.clubs.ClubActivityKind
import org.ntust.app.tigerduck.clubs.ClubOccurrence
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.ui.haptics.Haptics
import org.ntust.app.tigerduck.ui.screen.classtable.clubs.ClubActivityDetailContent
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The location and time cards on a course's and a club activity's sheet, and the instructor row, as
 * iOS `ExpandableCard` and `CopyableDetailRow.instructor` (tigerduck-app#1085, #1087, #1317): a tap
 * or a long press copies a location; a value too long for one line opens across the row over the
 * other card, or taller in place where the cards stack; a tap on it or anywhere else on the sheet
 * closes it. The time copies nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = ExpandableCardTest.App::class, qualifiers = "en-w360dp-h1000dp")
// Real text, so whether a location fits one line is measured as on a phone.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExpandableCardTest {
    /** A plain Application, but for the haptic a copy asks its preferences for. */
    class App : Application(), GeneratedComponentManager<Any> {
        private val component by lazy {
            object : Haptics.PrefsEntryPoint, GeneratedComponent {
                override fun appPreferences() = AppPreferences(this@App)
            }
        }

        override fun generatedComponent(): Any = component
    }

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun text(id: Int) = composeRule.activity.getString(id)

    private val accessibility get() = shadowOf(composeRule.activity.getSystemService(AccessibilityManager::class.java))

    // Robolectric keeps the accessibility service's state between tests.
    @Before
    fun talkBackOff() = accessibility.setTouchExplorationEnabled(false)

    private val clipboard get() = composeRule.activity.getSystemService(ClipboardManager::class.java)
    private fun clip(): String? = clipboard.primaryClip?.getItemAt(0)?.text?.toString()

    private val long = "International Building IB-301, Research Building RB-105 and TR-313"
    private val course = Course(courseNo = "CS3001301", courseName = "Operating Systems", instructor = "Ada Lovelace")

    /** Presses of the sheet's button below the cards. */
    private var buttonPresses = 0
    private lateinit var sheetScroll: ScrollState

    /** As CourseDetailSheetPage frames it: the host on the sheet's outer node, then its scroll. */
    private fun show(classroom: String, instructor: String = course.instructor, fontScale: Float = 1f, time: String = "09:10\u202F–\u200912:00") {
        composeRule.setContent {
            sheetScroll = rememberScrollState()
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                ExpandableCardHost { host ->
                    Column(host.fillMaxSize().testTag("sheet").verticalScroll(sheetScroll).padding(16.dp)) {
                        CourseDetailContent(
                            course = course.copy(instructor = instructor),
                            title = "Operating Systems",
                            classroom = classroom,
                            timeRange = time,
                            assignments = emptyList(),
                            onRename = null,
                            onOpenInMoodle = null,
                        )
                        Text("Elsewhere", Modifier.testTag("elsewhere").padding(24.dp))
                        Text("Button", Modifier.testTag("button").clickable { buttonPresses++ }.padding(24.dp))
                        // Taller than the window, so the sheet scrolls.
                        Spacer(Modifier.height(2000.dp))
                    }
                }
            }
        }
    }

    private fun card(value: String) = composeRule.onNode(hasText(value, substring = true) and hasText(text(R.string.course_detail_classroom_label)))
    private fun bounds(node: SemanticsNodeInteraction): Rect = node.fetchSemanticsNode().boundsInRoot
    private fun timeCard() = bounds(composeRule.onNodeWithText(text(R.string.course_detail_time_label), useUnmergedTree = true))

    private fun timeCard(value: String) = composeRule.onNode(hasText(value, substring = true) and hasText(text(R.string.course_detail_time_label)))

    private fun lines(value: String): TextLayoutResult {
        val node = composeRule.onNode(hasText(value), useUnmergedTree = true).fetchSemanticsNode()
        val results = mutableListOf<TextLayoutResult>()
        val _ = node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        return results.single()
    }

    private fun clickLabel(node: SemanticsNodeInteraction): String? =
        node.fetchSemanticsNode().config.getOrNull(SemanticsActions.OnClick)?.label

    @Test
    fun `a tap copies a location that fits, and the card stays beside the time card`() {
        show("TR-313")
        val before = bounds(card("TR-313"))

        card("TR-313").performClick()

        assertEquals("TR-313", clip())
        assertEquals(before, bounds(card("TR-313")))
        assertTrue("the time card is covered", timeCard().left >= before.right)
        assertEquals(text(R.string.class_table_copy_location), clickLabel(card("TR-313")))
    }

    @Test
    fun `a long location opens across the row over the time card, whole, and a tap on it closes it without a copy`() {
        show(long)
        val closed = bounds(card(long))
        assertEquals(1, lines(long).lineCount)
        assertTrue("the closed card is taller than the time card's row: $closed", closed.height < 100f)

        card(long).performClick()

        assertEquals(long, clip())
        val open = bounds(card(long))
        assertTrue("not across the row: $closed to $open, time card ${timeCard()}", open.right >= timeCard().right)
        val whole = lines(long)
        assertTrue(
            "the whole location is not shown: ${whole.lineCount} lines, overflow ${whole.hasVisualOverflow}, ${whole.size}, $open",
            whole.lineCount > 1 && !whole.hasVisualOverflow,
        )

        clipboard.setPrimaryClip(ClipData.newPlainText("other", "other"))
        card(long).performClick()

        assertEquals(closed, bounds(card(long)))
        assertEquals("other", clip())
    }

    @Test
    fun `a tap anywhere else on the sheet closes the open card`() {
        show(long)
        val closed = bounds(card(long))
        card(long).performClick()

        composeRule.onNodeWithTag("elsewhere").performClick()

        assertEquals(closed, bounds(card(long)))
    }

    @Test
    fun `a tap on a button off the open card closes the card and presses the button, once`() {
        show(long)
        val closed = bounds(card(long))
        card(long).performClick()
        assertTrue("the card did not open", bounds(card(long)).right >= timeCard().right)

        composeRule.onNodeWithTag("button").performClick()

        assertEquals(closed, bounds(card(long)))
        assertEquals(1, buttonPresses)
    }

    @Test
    fun `a scroll of the sheet leaves the open card open`() {
        show(long)
        card(long).performClick()
        val open = bounds(card(long))
        assertTrue("the card did not open", open.right >= timeCard().right)

        composeRule.onNodeWithTag("sheet").performTouchInput { swipeUp() }
        assertTrue("the sheet did not scroll", sheetScroll.value > 0)
        // Back to the top, with no touch, so the card is in view to be measured.
        composeRule.runOnIdle { runBlocking { sheetScroll.scrollTo(0) } }

        assertEquals("the scroll closed the card", open, bounds(card(long)))
        assertTrue("the scroll closed the card", lines(long).lineCount > 1)
    }

    @Test
    fun `a long press copies the location too`() {
        show("TR-313")

        card("TR-313").performTouchInput { longClick() }

        assertEquals("TR-313", clip())
    }

    @Test
    fun `an empty location shows the dash and copies nothing`() {
        show("   ")

        composeRule.onNode(hasText("—")).assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
        composeRule.onNode(hasText(text(R.string.course_detail_classroom_label)))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
        assertNull(clip())
    }

    @Test
    @Config(qualifiers = "en-w316dp-h1200dp")
    fun `where the cards stack, the open card grows in place and pushes the time card down`() {
        show(long, fontScale = 1.5f)
        val closed = bounds(card(long))
        assertTrue("the cards are not stacked", timeCard().top >= closed.bottom)

        card(long).performClick()

        val open = bounds(card(long))
        assertEquals(closed.width, open.width, 0.5f)
        assertTrue("the card did not grow: $closed to $open", open.height > closed.height)
        assertTrue("the time card is covered", timeCard().top >= open.bottom)
    }

    @Test
    fun `with TalkBack on a tap only copies, as TalkBack reads the whole location`() {
        accessibility.setTouchExplorationEnabled(true)
        show(long)
        val closed = bounds(card(long))

        card(long).performClick()

        assertEquals(long, clip())
        assertEquals(closed, bounds(card(long)))
    }

    @Test
    fun `a time that fits is a plain card`() {
        show("TR-313")

        composeRule.onNodeWithText("09:10\u202F–\u200912:00").assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
    }

    @Test
    fun `a long time opens over the location on a tap or a long press, copies nothing, and closes on a tap on it or elsewhere`() {
        show("TR-313", time = LONG_TIME)
        val closed = bounds(timeCard(LONG_TIME))
        assertEquals(1, lines(LONG_TIME).lineCount)

        timeCard(LONG_TIME).performClick()
        val open = bounds(timeCard(LONG_TIME))
        assertTrue("not across the row: $closed to $open", open.left < closed.left)
        assertTrue("the whole time is not shown", lines(LONG_TIME).lineCount > 1 && !lines(LONG_TIME).hasVisualOverflow)

        timeCard(LONG_TIME).performClick()
        assertEquals(closed, bounds(timeCard(LONG_TIME)))

        timeCard(LONG_TIME).performTouchInput { longClick() }
        assertEquals(open, bounds(timeCard(LONG_TIME)))
        composeRule.onNodeWithTag("elsewhere").performClick()
        assertEquals(closed, bounds(timeCard(LONG_TIME)))
        assertNull(clip())
    }

    @Test
    @Config(qualifiers = "en-w316dp-h1600dp")
    fun `one card is open at a time`() {
        show(long, fontScale = 1.5f, time = LONG_TIME)
        val closed = bounds(card(long))
        card(long).performClick()
        assertTrue("the location did not open", bounds(card(long)).height > closed.height)

        timeCard(LONG_TIME).performClick()

        assertEquals(closed, bounds(card(long)))
        assertTrue("the time did not open", lines(LONG_TIME).lineCount > 1)
    }

    @Test
    fun `with TalkBack on a long time takes no tap`() {
        accessibility.setTouchExplorationEnabled(true)
        show("TR-313", time = LONG_TIME)

        composeRule.onNodeWithText(LONG_TIME).assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
    }

    @Test
    fun `the instructor row copies the name, labeled for TalkBack, and the code row keeps its own label`() {
        show("TR-313")
        val instructor = composeRule.onNode(hasText("Ada Lovelace"))

        instructor.performClick()

        assertEquals("Ada Lovelace", clip())
        assertEquals(text(R.string.course_detail_copy_instructor), clickLabel(instructor))
        assertEquals(text(R.string.course_detail_copy_code), clickLabel(composeRule.onNode(hasText("CS3001301"))))
    }

    @Test
    fun `a blank instructor shows the dash and copies nothing`() {
        show("TR-313", instructor = "  ")

        composeRule.onNode(hasText("—")).assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
        composeRule.onNode(hasText(text(R.string.course_detail_instructor_label)))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
    }

    @Test
    fun `a club activity's location card copies and opens too`() {
        val club = ClubOccurrence(
            id = 1, clubId = 9001, clubName = "Chess Club", color = 0x3366CC, priority = 0, day = "2026-11-09",
            start = 19 * 60, end = 21 * 60, location = long, kind = ClubActivityKind.Event, name = "Practice", content = "",
        )
        composeRule.setContent { ExpandableCardHost { host -> ClubActivityDetailContent(club, host) } }
        val location = composeRule.onNode(hasText(long, substring = true) and hasText(text(R.string.class_table_club_location_label)))

        location.performClick()

        assertEquals(long, clip())
        assertTrue("the whole location is not shown", lines(long).lineCount > 1)
    }

    private companion object {
        const val LONG_TIME = "M3, M4, T1, T2, W6, W7, R8, R9, F3, F4, S1, S2, S3, S4, U6, U7, U8"
    }
}
