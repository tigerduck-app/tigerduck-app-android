package org.ntust.app.tigerduck.ui.screen.whatsnew

import android.app.Application
import android.content.Context
import android.content.res.Configuration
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
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.network.model.PortalLink
import org.ntust.app.tigerduck.ui.component.FlashHighlight
import org.ntust.app.tigerduck.ui.screen.informationsystem.PortalSearch
import org.ntust.app.tigerduck.ui.screen.settings.SettingsRow
import org.ntust.app.tigerduck.ui.screen.settings.SettingsSearch
import org.ntust.app.tigerduck.ui.screen.settings.SettingsState
import org.ntust.app.tigerduck.ui.screen.settings.supportedLanguageTagsFromLocaleConfig
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

/**
 * 4.1.0's Information System and Settings search demos: each draws through its loop, animated and
 * still, in both languages, heard as its one description; and what each types finds, through the
 * app's own search, the very row it then taps.
 */
@RunWith(RobolectricTestRunner::class)
// A plain Application: the real one is a Hilt app these tests do not need.
@Config(application = Application::class)
class Release410InfoSettingsDemosTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    /** A demo: its page, the start of its description, and text it shows that TalkBack mustn't hear separately. */
    private class Demo(val page: WhatsNewPage.Feature, val description: WhatsNewText, val hidden: List<WhatsNewText>)

    /** An app string: the same in both of the demo's languages, which follow the app's locale for these. */
    private fun string(id: Int) = composeRule.activity.getString(id).let { WhatsNewText(en = it, zhHant = it) }

    /** An app string as the Settings demo reads it: in each of the demo's languages. */
    private fun settingsString(id: Int) = WhatsNewText(
        en = settingsSearchDemoLabels(composeRule.activity, WhatsNewLanguage.En)(id),
        zhHant = settingsSearchDemoLabels(composeRule.activity, WhatsNewLanguage.ZhHant)(id),
    )

    private val demos: List<Demo> by lazy {
        listOf(
            Demo(
                informationSystemPage(),
                WhatsNewText(en = "Demo: from More, Information System opens", zhHant = "示範：從「更多」打開資訊系統"),
                listOf(
                    string(R.string.information_system_search_prompt),
                    string(R.string.browser_signed_in),
                    infoSystemDemoHit.name,
                    WhatsNewText(en = "Opens signed in", zhHant = "直接登入"),
                ),
            ),
            Demo(
                settingsSearchPage(),
                WhatsNewText(en = "Demo: from More, Settings opens", zhHant = "示範：從「更多」打開設定"),
                listOf(
                    settingsString(R.string.settings_display_size_title),
                    settingsString(R.string.settings_section_appearance),
                    WhatsNewText(en = "Pull down to search", zhHant = "往下拉就能搜尋"),
                ),
            ),
        )
    }

    @Test
    fun `both demos draw through their loop, animated and still, in both languages`() {
        var language by mutableStateOf(WhatsNewLanguage.En)
        var animate by mutableStateOf(true)
        var index by mutableIntStateOf(0)
        // Off before the content is set: turned off after it, the first demo's loop would stay at its start.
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
            composeRule.waitForIdle()
            // Through two whole loops (each is under 12 s), past the reset, a step at a time.
            repeat(26) { composeRule.mainClock.advanceTimeBy(1_000) }
            val demo = demos[i]
            composeRule.onAllNodesWithContentDescription(demo.description.resolve(lang), substring = true)
                .assertCountEquals(1)
            demo.hidden.forEach { text ->
                composeRule.onAllNodesWithText(text.resolve(lang), substring = true).assertCountEquals(0)
            }
        }
    }

    @Test
    fun `the pages keep their ids and describe their demos as demos`() {
        assertEquals("information-system", informationSystemPage().id)
        assertEquals("settings-search", settingsSearchPage().id)
        for (description in listOf(infoSystemDemoDescription, settingsSearchDemoDescription)) {
            assertTrue(description.en, description.en.startsWith("Demo: "))
            assertTrue(description.zhHant, description.zhHant.startsWith("示範："))
        }
    }

    private fun localized(locale: Locale): Context {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val config = Configuration(app.resources.configuration).apply { setLocale(locale) }
        return app.createConfigurationContext(config)
    }

    private fun links(language: WhatsNewLanguage) =
        infoSystemDemoLinks.map { PortalLink(it.category, it.name.resolve(language), it.url) }

    @Test
    fun `what the Information System demo types finds the link it opens, by the real search`() {
        val zh = links(WhatsNewLanguage.ZhHant)
        val en = links(WhatsNewLanguage.En)

        val inChinese = PortalSearch.search(PortalSearch.pairs(zh, en), infoSystemDemoQuery.zhHant, uiEnglish = false)
        val inEnglish = PortalSearch.search(PortalSearch.pairs(en, zh), infoSystemDemoQuery.en, uiEnglish = true)

        assertEquals(listOf(infoSystemDemoHit.name.zhHant), inChinese.map { it.name })
        assertEquals(listOf(infoSystemDemoHit.name.en), inEnglish.map { it.name })
        assertEquals(infoSystemDemoHit.url, inEnglish.single().url)
    }

    /** Every row shown: what the search finds must not hang on what this phone happens to hide. */
    private val everything = SettingsState(
        schoolSignedIn = true, mailSignedIn = true, librarySignedIn = true, tigerSyncOn = true,
        coursesInEnglish = true, usesEnglishClassroomNames = true, hasFlipToLibrary = true, hasWatch = true,
        hasLiveUpdateGradient = true, hasUpdateCheck = true, hasWhatsNew = true, hasMoodleApp = true,
        hasImportedClassTables = true,
    )

    @Test
    fun `what the Settings demo types finds Display and text size, then its page's two Text sizes, by the real search`() {
        for ((locale, query) in listOf(Locale.US to settingsSearchDemoQuery.en, Locale.TAIWAN to settingsSearchDemoQuery.zhHant)) {
            val context = localized(locale)
            for (state in listOf(SettingsState(), everything)) {
                val results = SettingsSearch.results(query, state, context::getString)
                assertEquals(
                    "$locale $query",
                    listOf(
                        null, R.string.settings_display_size_app_section to R.string.settings_display_size_text,
                        R.string.settings_display_size_widget_section to R.string.settings_display_size_text,
                    ),
                    results.map { result -> result.item?.let { it.section to it.title } },
                )
                assertTrue("$locale $query", results.all { it.row == SettingsRow.DISPLAY_SIZE })
            }
        }
    }

    @Test
    fun `the Settings demo shows what the real search finds for its query, its row first`() {
        for (locale in listOf(Locale.US, Locale.TAIWAN)) {
            val context = localized(locale)
            val query = if (locale == Locale.US) settingsSearchDemoQuery.en else settingsSearchDemoQuery.zhHant
            val shown = settingsSearchDemoResults(query, context::getString)
            assertEquals("$locale", SettingsSearch.results(query, SettingsState(), context::getString).map { it.text }, shown)
            assertEquals("$locale", SettingsSearch.path(SettingsRow.DISPLAY_SIZE, context::getString).joinToString(" › "), shown.first())
        }
    }

    @Test
    fun `the Settings demo finds Display and text size first in every language the app ships`() {
        val tags = supportedLanguageTagsFromLocaleConfig(ApplicationProvider.getApplicationContext())
        // Among them, languages whose own words for it hold neither query's.
        assertTrue("$tags", listOf("ja", "ko", "de", "fr", "it", "vi").all { it in tags })
        // The languages whose demo lists something else first, or nothing.
        val missed = tags.filter { tag ->
            // As What's New picks the language from the app's.
            val language = WhatsNewLanguage.of(tag)
            val label = settingsSearchDemoLabels(localized(Locale.forLanguageTag(tag)), language)
            val shown = settingsSearchDemoResults(settingsSearchDemoQuery.resolve(language), label)
            shown.firstOrNull() != SettingsSearch.path(SettingsRow.DISPLAY_SIZE, label).joinToString(" › ")
        }
        assertEquals(emptyList<String>(), missed)
    }

    @Test
    fun `after the scroll, the found row flashes twice, the app's flash, before the finger presses it`() {
        val steps = (0..2_000).map { it / 2_000f }
        val lit = steps.filter { settingsSearchDemoFlash(it) > 0f }
        assertTrue(lit.isNotEmpty())
        assertTrue("flashes before the scroll ends", lit.first() >= SETTINGS_SEARCH_SCROLLED)
        assertTrue("flashes into the press", lit.last() < SETTINGS_SEARCH_ROW_PRESS)
        // As long as the app's, on the demo's clock.
        assertEquals(FlashHighlight.MILLIS / SETTINGS_SEARCH_MILLIS.toFloat(), lit.last() - lit.first(), 0.002f)
        // Two pulses: two peaks lit fully, dark between them.
        val peaks = steps.zipWithNext().zipWithNext().count { (a, b) ->
            val (before, at) = a
            settingsSearchDemoFlash(at) > settingsSearchDemoFlash(before) && settingsSearchDemoFlash(at) >= settingsSearchDemoFlash(b.second) &&
                settingsSearchDemoFlash(at) > 0.99f
        }
        assertEquals(2, peaks)
    }

    @Test
    fun `the Information System page says where it is in the app's own words`() {
        val en = localized(Locale.US)
        val zh = localized(Locale.TAIWAN)
        for ((context, body) in listOf(en to informationSystemPage().body.en, zh to informationSystemPage().body.zhHant)) {
            assertTrue(body, body.contains(context.getString(R.string.feature_more)))
            assertTrue(body, body.contains(context.getString(R.string.feature_information_system)))
        }
    }
}
