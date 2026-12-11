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
 * 4.1.1's demos, mail flags, the class table's long presses and the notification settings with and
 * without push: each draws through its loop, animated or still, in both languages, and TalkBack
 * hears it as the one description, not the mock's menus, sheets and switches.
 */
@RunWith(RobolectricTestRunner::class)
// A plain Application: the real one is a Hilt app these tests do not need.
@Config(application = Application::class)
class Release411DemosTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    /** A demo: its page, the start of its description, and text it shows that TalkBack mustn't hear separately. */
    private class Demo(val page: WhatsNewPage, val description: WhatsNewText, val hidden: List<WhatsNewText>)

    /** An app string: the same in both of the demo's languages, which follow the app's locale for these. */
    private fun string(id: Int) = composeRule.activity.getString(id).let { WhatsNewText(en = it, zhHant = it) }

    private val demos: List<Demo> by lazy {
        listOf(
            Demo(
                mailFlagPage(),
                WhatsNewText(en = "Demo: in School Mail, a long press on a message", zhHant = "示範：在信箱長按一封信"),
                listOf(
                    string(R.string.school_mail_flag),
                    string(R.string.school_mail_move_to),
                    WhatsNewText(en = "Guitar Club", zhHant = "吉他社"),
                    WhatsNewText(en = "Flagged, in orange", zhHant = "加上橘色旗標"),
                ),
            ),
            Demo(
                classTableLongPressPage(),
                WhatsNewText(en = "Demo: a long press on a club activity", zhHant = "示範：在課表長按社團活動"),
                listOf(
                    string(R.string.class_table_club_ignore_activity),
                    string(R.string.class_table_club_unsubscribe_action),
                    string(R.string.course_detail_classroom_label),
                    WhatsNewText(en = "Lecture Hall", zhHant = "階梯教室"),
                ),
            ),
            Demo(
                notificationSettingsPage(hasPush = true),
                WhatsNewText(en = "Demo: from Settings, Notifications", zhHant = "示範：從設定的「通知」"),
                listOf(
                    string(R.string.bulletin_push_status_label),
                    string(R.string.bulletin_rules_header),
                    WhatsNewText(en = "Subscribed forum posts", zhHant = "已訂閱的討論區文章"),
                ),
            ),
            Demo(
                notificationSettingsPage(hasPush = false),
                WhatsNewText(en = "Demo: from Settings, Notifications", zhHant = "示範：從設定的「通知」"),
                listOf(
                    string(R.string.moodle_notification_settings_title),
                    WhatsNewText(en = "Forum digests", zhHant = "討論區摘要"),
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
