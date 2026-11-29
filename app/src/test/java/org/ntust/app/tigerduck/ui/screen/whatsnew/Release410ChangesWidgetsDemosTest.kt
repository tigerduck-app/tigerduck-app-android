package org.ntust.app.tigerduck.ui.screen.whatsnew

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 4.1.0's course changes and widgets-and-watch pages: each demo draws, animated or still, in both
 * languages, and TalkBack hears it as the one description, not its screens' text or captions. A
 * phone with no watch app (F-Droid has no Wear OS) hears and reads nothing of the watch.
 */
@RunWith(RobolectricTestRunner::class)
// A plain Application: the real one is a Hilt app these tests do not need.
@Config(application = Application::class)
class Release410ChangesWidgetsDemosTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    /** A demo: its page, the start of its description, and text it shows that TalkBack mustn't hear separately. */
    private class Demo(val page: WhatsNewPage.Feature, val description: WhatsNewText, val hidden: List<WhatsNewText>)

    /** An app string: the same in both of the demo's languages, which follow the app's locale for these. */
    private fun string(id: Int) = composeRule.activity.getString(id).let { WhatsNewText(en = it, zhHant = it) }

    private val demos: List<Demo> by lazy {
        val widgetHidden = listOf(
            string(R.string.widget_class_table_choose),
            string(R.string.widget_class_table_own),
            WhatsNewText(en = "A classmate's class table", zhHant = "同學的課表"),
        )
        listOf(
            Demo(
                courseChangesPage(),
                WhatsNewText(en = "Demo: on the class table", zhHant = "示範：課表上"),
                listOf(
                    string(R.string.course_detail_changes),
                    string(R.string.course_change_online),
                    string(R.string.course_card_cancelled),
                    WhatsNewText(en = "Physics", zhHant = "普通物理"),
                ),
            ),
            Demo(
                widgetsWatchPage(hasWatch = { true }),
                WhatsNewText(en = "Demo: a Today widget", zhHant = "示範：桌面上的「今日」小工具"),
                widgetHidden + string(R.string.watch_now_next_title),
            ),
            Demo(
                widgetsWatchPage(hasWatch = { false }),
                WhatsNewText(en = "Demo: a Today widget", zhHant = "示範：桌面上的「今日」小工具"),
                widgetHidden,
            ),
        )
    }

    private fun WhatsNewPage.Feature.demo(): WhatsNewVisual.Custom = visual as WhatsNewVisual.Custom

    @Test
    fun `every demo draws through its loop, animated and still, in both languages`() {
        var language by mutableStateOf(WhatsNewLanguage.En)
        var animate by mutableStateOf(true)
        var index by mutableStateOf(0)
        // Held before the content is set: held after, the first demo's loop is cancelled and stays at its start.
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalWhatsNewLanguage provides language) {
                    // As wide as What's New's page on a small phone.
                    Box(Modifier.width(312.dp)) { demos[index].page.demo().content(animate) }
                }
            }
        }
        for (i in demos.indices) for (lang in WhatsNewLanguage.entries) for (moving in listOf(true, false)) {
            index = i
            language = lang
            animate = moving
            // With the clock held, the change reaches the screen once the main thread has run.
            composeRule.waitForIdle()
            // Through two whole loops, past the reset, a step at a time.
            repeat(24) { composeRule.mainClock.advanceTimeBy(1_000) }
            val demo = demos[i]
            composeRule.onAllNodesWithContentDescription(demo.description.resolve(lang), substring = true)
                .assertCountEquals(1)
            demo.hidden.forEach { text ->
                composeRule.onAllNodesWithText(text.resolve(lang), substring = true).assertCountEquals(0)
            }
        }
    }

    @Test
    fun `the pages keep the ids the catalog names`() {
        assertEquals("course-changes", courseChangesPage().id)
        assertEquals("widgets-watch", widgetsWatchPage(hasWatch = { true }).id)
        assertEquals("widgets-watch", widgetsWatchPage(hasWatch = { false }).id)
    }

    /** Whether [text] names the watch in either language. */
    private fun namesWatch(text: WhatsNewText): Boolean =
        text.en.contains("watch", ignoreCase = true) || text.zhHant.contains("手錶")

    @Test
    fun `the widgets page names the watch only where there is one`() {
        val withWatch = widgetsWatchPage(hasWatch = { true })
        assertTrue(namesWatch(withWatch.body))

        val without = widgetsWatchPage(hasWatch = { false })
        assertFalse(namesWatch(without.title))
        assertFalse(namesWatch(without.body))
        // The widgets are still the page's news.
        assertTrue(without.body.en.contains("widget", ignoreCase = true))
        assertTrue(without.body.zhHant.contains("小工具"))
    }

    @Test
    fun `the course changes page names the watch only where there is one, with reminders, Home and widgets either way`() {
        assertTrue(namesWatch(courseChangesPage().body))
        val without = courseChangesPage(hasWatch = { false })
        assertFalse(namesWatch(without.title))
        assertFalse(namesWatch(without.body))
        for (word in listOf("reminders", "Home", "widgets")) assertTrue(word, without.body.en.contains(word))
        for (word in listOf("上課提醒", "首頁", "小工具")) assertTrue(word, without.body.zhHant.contains(word))
    }

    @Test
    fun `without a watch, the widgets demo neither draws nor describes one`() {
        var hasWatch by mutableStateOf(true)
        composeRule.setContent {
            MaterialTheme {
                Box(Modifier.width(312.dp)) { widgetsWatchPage(hasWatch = { hasWatch }).demo().content(false) }
            }
        }
        composeRule.onAllNodesWithContentDescription("watch", substring = true, ignoreCase = true).assertCountEquals(1)
        // The demo is one node, its drawing hidden from TalkBack: the watch shows in its width.
        val withWatch = composeRule.onNodeWithContentDescription("Demo: a Today widget", substring = true)
            .getUnclippedBoundsInRoot().width
        assertTrue("$withWatch", withWatch > MockScreenWidth)

        hasWatch = false
        composeRule.waitForIdle()

        composeRule.onAllNodesWithContentDescription("watch", substring = true, ignoreCase = true).assertCountEquals(0)
        composeRule.onNodeWithContentDescription("Demo: a Today widget", substring = true)
            .assertWidthIsEqualTo(MockScreenWidth)
    }

    @Test
    fun `the watch counts down each second, as its Now and Next card reads`() {
        val second = 1_000f / WIDGETS_WATCH_LOOP_MILLIS
        assertEquals("47:00", watchCountdownAt(0f))
        assertEquals("47:00", watchCountdownAt(second * 0.9f))
        assertEquals("46:59", watchCountdownAt(second))
        assertEquals("46:50", watchCountdownAt(second * 10))
        // From an hour, hours, minutes and seconds, as the watch's own countdownText.
        assertEquals("1:50:00", watchCountdownText(110 * 60L))
        assertEquals("9:05", watchCountdownText(9 * 60L + 5))
    }
}
