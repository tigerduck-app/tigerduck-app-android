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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 4.2.0's demos, pairing with a pen pal, a pen pal's switches and rename, and where Share class
 * table and Export class table are: each draws through its loop, animated or still, in both
 * languages, and TalkBack hears it as the one description, not the mock's dialogs, rows and menus.
 */
@RunWith(RobolectricTestRunner::class)
// A plain Application: the real one is a Hilt app these tests do not need.
@Config(application = Application::class)
class Release420DemosTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    /** A demo: its page, the start of its description, and text it shows that TalkBack mustn't hear separately. */
    private class Demo(val page: WhatsNewPage, val description: WhatsNewText, val hidden: List<WhatsNewText>)

    /** An app string: the same in both of the demo's languages, which follow the app's locale for these. */
    private fun string(id: Int) = composeRule.activity.getString(id).let { WhatsNewText(en = it, zhHant = it) }

    private val demos: List<Demo> by lazy {
        listOf(
            Demo(
                penPalsPage(),
                WhatsNewText(en = "Demo: one phone shows its pen pal QR code", zhHant = "示範：一支手機顯示筆友 QR Code"),
                listOf(
                    string(R.string.action_scan),
                    string(R.string.pen_pal_add_title),
                    string(R.string.pen_pal_request_title),
                    string(R.string.pen_pal_refuse),
                    string(R.string.pen_pal_added_title),
                    string(R.string.class_table_share),
                ),
            ),
            Demo(
                penPalSharingPage(),
                WhatsNewText(en = "Demo: in Class tables", zhHant = "示範：在「課表清單」"),
                listOf(
                    string(R.string.pen_pal_allow_section),
                    string(R.string.pen_pal_switch_live),
                    string(R.string.pen_pal_end),
                    string(R.string.class_table_rename_title),
                ),
            ),
            Demo(
                shareAndExportPage(),
                WhatsNewText(en = "Demo: More actions on the class table", zhHant = "示範：在課表點「更多操作」"),
                listOf(
                    string(R.string.class_table_export_ics),
                    string(R.string.class_table_list_title),
                    string(R.string.class_table_share_tat_compatible),
                ),
            ),
        )
    }

    @Test
    fun `every demo draws through its loop, animated and still, in both languages`() {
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
            // Through a whole loop and past its reset, a step at a time: the longest runs 15 s.
            repeat(32) { composeRule.mainClock.advanceTimeBy(1_000) }
            val demo = demos[i]
            composeRule.onAllNodesWithContentDescription(demo.description.resolve(lang), substring = true)
                .assertCountEquals(1)
            demo.hidden.forEach { text ->
                composeRule.onAllNodesWithText(text.resolve(lang), substring = true).assertCountEquals(0)
            }
        }
    }

    private fun WhatsNewPage.Feature.customVisual(): WhatsNewVisual.Custom = visual as WhatsNewVisual.Custom
}
