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
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 4.1.0's class table demos, clubs and the ⋮ menu's week and ICS export: each draws through its
 * loop, animated or still, in both languages, and TalkBack hears it as the one description, not
 * the mock's menu, sheets and file name.
 */
@RunWith(RobolectricTestRunner::class)
// A plain Application: the real one is a Hilt app these tests do not need.
@Config(application = Application::class)
class Release410ClassTableDemosTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    /** A demo: its page, the start of its description, and text it shows that TalkBack mustn't hear separately. */
    private class Demo(val page: WhatsNewPage, val description: WhatsNewText, val hidden: List<WhatsNewText>)

    /** An app string: the same in both of the demo's languages, which follow the app's locale for these. */
    private fun string(id: Int) = composeRule.activity.getString(id).let { WhatsNewText(en = it, zhHant = it) }

    private val demos: List<Demo> by lazy {
        listOf(
            Demo(
                clubsPage(),
                WhatsNewText(en = "Demo: on the class table, More actions, then Subscribe to clubs", zhHant = "示範：在課表點「更多操作」、「訂閱社團」"),
                listOf(
                    string(R.string.class_table_subscribe_clubs),
                    string(R.string.class_table_club_section_all),
                    string(R.string.class_table_club_section_subscribed),
                    WhatsNewText(en = "Guitar Club", zhHant = "吉他社"),
                ),
            ),
            Demo(
                classTableMenuPage(),
                WhatsNewText(en = "Demo: the class table's corner shows the week, W12", zhHant = "示範：課表左上角顯示第 12 週"),
                listOf(
                    string(R.string.class_table_export_screenshot),
                    string(R.string.class_table_export_ics),
                    WhatsNewText(en = "115-1.ics", zhHant = "115-1.ics"),
                    WhatsNewText(en = "W12", zhHant = "W12"),
                    WhatsNewText(en = "Week 12 of the term", zhHant = "學期第 12 週"),
                    WhatsNewText(en = "The whole term, as an ICS file", zhHant = "整學期的課，存成 ICS 檔"),
                ),
            ),
        )
    }

    @Test
    fun `both demos draw through their loops, animated and still, in both languages`() {
        var language by mutableStateOf(WhatsNewLanguage.En)
        var animate by mutableStateOf(true)
        var index by mutableStateOf(0)
        // Held from the start: an infinite animation started while the clock runs by itself is
        // cancelled in a test, and the first demo would stand still at the start of its loop.
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalWhatsNewLanguage provides language) {
                    // As wide as What's New's page on a small phone.
                    Box(Modifier.width(312.dp)) { (demos[index].page as WhatsNewPage.Feature).customVisual().content(animate) }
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
    fun `the pages keep the ids the catalog and replays know them by`() {
        assertEquals("clubs", clubsPage().id)
        assertEquals("class-table-menu", classTableMenuPage().id)
    }

    @Test
    fun `both pages have copy in both languages, and their demos are custom`() {
        for (page in listOf(clubsPage(), classTableMenuPage())) {
            for (lang in WhatsNewLanguage.entries) {
                assertTrue(page.id, page.title.resolve(lang).isNotBlank())
                assertTrue(page.id, page.body.resolve(lang).isNotBlank())
            }
            page.customVisual()
        }
    }

    private fun WhatsNewPage.Feature.customVisual(): WhatsNewVisual.Custom = visual as WhatsNewVisual.Custom
}
