package org.ntust.app.tigerduck.ui.screen.whatsnew

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import org.ntust.app.tigerduck.util.PageZoom
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 4.1.0's App icon and mail text size pages: each demo draws, animated or still, in both
 * languages, and TalkBack hears it as the one description, not the text on its mock screens.
 */
@RunWith(RobolectricTestRunner::class)
// A plain Application: the real one is a Hilt app these tests do not need.
@Config(application = Application::class)
class Release410IconMailDemosTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    /** A demo: its page, the start of its description, and text it shows that TalkBack mustn't hear separately. */
    private class Demo(val page: WhatsNewPage.Feature, val description: WhatsNewText, val hidden: List<WhatsNewText>)

    /** An app string: the same in both of the demo's languages, which follow the app's locale for these. */
    private fun string(id: Int) = composeRule.activity.getString(id).let { WhatsNewText(en = it, zhHant = it) }

    private val demos: List<Demo> by lazy {
        listOf(
            Demo(
                appIconPage(),
                WhatsNewText(en = "Demo: from Settings, Other settings, App icon", zhHant = "示範：從設定的「其他設定」進入「程式圖標」"),
                listOf(
                    string(R.string.settings_app_icon),
                    string(R.string.settings_app_icon_default),
                    string(R.string.app_icon_name_tigerduck_christmas),
                ),
            ),
            Demo(
                mailTextSizePage(),
                WhatsNewText(en = "Demo: in a School Mail message, More actions opens", zhHant = "示範：在校園信箱的一封信點「更多操作」"),
                listOf(
                    string(R.string.school_mail_view_formatted),
                    string(R.string.school_mail_move_to),
                    string(R.string.school_mail_delete),
                    // The text size, as the menu writes it.
                    WhatsNewText(en = "100%", zhHant = "100%"),
                ),
            ),
        )
    }

    @Test
    fun `the pages are App icon's and the mail text size's`() {
        assertEquals(listOf("app-icon", "mail-text-size"), listOf(appIconPage(), mailTextSizePage()).map { it.id })
    }

    @Test
    fun `each page says where to find it, in both languages`() {
        val icon = appIconPage().body
        assertTrue(icon.en, "Settings › Other settings › App icon" in icon.en)
        assertTrue(icon.zhHant, "設定 › 其他設定 › 程式圖標" in icon.zhHant)
        val mail = mailTextSizePage().body
        assertTrue(mail.en, "More actions" in mail.en && "50%" in mail.en && "200%" in mail.en)
        assertTrue(mail.zhHant, "更多操作" in mail.zhHant && "50%" in mail.zhHant && "200%" in mail.zhHant)
    }

    @Test
    fun `the mail demo's text size climbs in the menu's steps, then starts again at 100 percent`() {
        // Each size the loop shows, in order, without repeats.
        val sizes = (0..1_000).map { mailDemoTextSize(it / 1_000f) }
            .fold(emptyList<Int>()) { shown, size -> if (shown.lastOrNull() == size) shown else shown + size }

        assertEquals(listOf(PageZoom.DEFAULT, 110, 120, PageZoom.DEFAULT), sizes)
        // Each climb is one tap of Larger.
        assertEquals(PageZoom.zoomIn(sizes[0]), sizes[1])
        assertEquals(PageZoom.zoomIn(sizes[1]), sizes[2])
    }

    @Test
    fun `each demo draws through its loop, animated and still, in both languages`() {
        var language by mutableStateOf(WhatsNewLanguage.En)
        var animate by mutableStateOf(true)
        var index by mutableIntStateOf(0)
        // Held before anything is drawn: held after, the first demo's loop is dropped and it stays at its start.
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalWhatsNewLanguage provides language) {
                    // As wide as What's New's page on a small phone.
                    Box(Modifier.width(312.dp)) { (demos[index].page.visual as WhatsNewVisual.Custom).content(animate) }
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
            repeat(30) { composeRule.mainClock.advanceTimeBy(1_000) }
            val demo = demos[i]
            composeRule.onAllNodesWithContentDescription(demo.description.resolve(lang), substring = true)
                .assertCountEquals(1)
            demo.hidden.forEach { text ->
                composeRule.onAllNodesWithText(text.resolve(lang), substring = true).assertCountEquals(0)
            }
        }
    }
}
