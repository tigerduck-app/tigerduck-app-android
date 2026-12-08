package org.ntust.app.tigerduck.ui.screen.home

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import android.content.res.Configuration
import android.os.LocaleList
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.apphome.AppHome
import org.ntust.app.tigerduck.apphome.GreetingRule
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.util.Locale

/**
 * Home's title: the portal's greeting while one of its rules matches, in the app's language, else
 * the built-in one, read again at each of Home's minute ticks and as an answer comes in.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class HomeGreetingTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    /** 2026-12-02 11:59 in Taipei. */
    private var now: Instant = Instant.ofEpochSecond(1_796_140_800 + 11 * 3600 + 59 * 60)
    private var home: AppHome? = home()
    private val revision = MutableStateFlow(0L)

    private fun home() = AppHome(
        iconOrder = emptyList(),
        greetings = listOf(GreetingRule(1, "12:00", "13:00", emptyList(), null, null, 1, "午安呀", "Lunch time")),
        body = "{}",
        fetchedAtMs = 0L,
    )

    private val viewModel = HomeGreetingViewModel({ home }, revision, { "device-1" }, { now })

    /** Home as the UI shows it in [tag]. */
    private fun showIn(tag: String, version: () -> Long = { 0L }) = composeRule.setContent {
        val config = Configuration(LocalConfiguration.current).apply { setLocales(LocaleList(Locale.forLanguageTag(tag))) }
        CompositionLocalProvider(LocalConfiguration provides config) { Text(homeGreeting(version(), viewModel)) }
    }

    private fun text(id: Int) = composeRule.activity.getString(id)

    @Test
    fun `the portal's greeting shows only inside its window, read again at each minute tick`() {
        var version by mutableLongStateOf(0L)
        showIn("zh-Hant-TW") { version }
        composeRule.onNodeWithText("午安呀").assertDoesNotExist()

        now = now.plusSeconds(60)
        composeRule.runOnIdle { version++ }
        composeRule.onNodeWithText("午安呀").assertExists()

        now = now.plusSeconds(60 * 60)
        composeRule.runOnIdle { version++ }
        composeRule.onNodeWithText("午安呀").assertDoesNotExist()
    }

    @Test
    fun `an answer coming in shows at once`() {
        now = now.plusSeconds(60)
        home = null
        showIn("zh-Hant-TW")
        composeRule.onNodeWithText("午安呀").assertDoesNotExist()

        home = home()
        revision.value++
        composeRule.onNodeWithText("午安呀").assertExists()
    }

    @Test
    fun `English shows the English text, and a language with none the built-in greeting`() {
        now = now.plusSeconds(60)
        assertEquals("Lunch time", viewModel.portalGreeting("en-GB"))
        assertEquals("午安呀", viewModel.portalGreeting("yue-HK"))
        assertNull(viewModel.portalGreeting("ja-JP"))

        showIn("ja-JP")
        composeRule.onNodeWithText(text(R.string.greeting_afternoon)).assertExists()
    }

    @Test
    fun `the greeting follows the language the UI shows, not the app's stored choice, and changes with it`() {
        now = now.plusSeconds(60)
        // The phone in English, the app set to "Follow system", and Chinese picked for this app alone
        // in the phone's own settings: the UI is Chinese while the stored choice reads as English.
        // The greeting asks the UI, which the view model has no other way to know.
        var locale by mutableStateOf(Locale.forLanguageTag("zh-Hant-TW"))
        composeRule.setContent {
            val config = Configuration(LocalConfiguration.current).apply { setLocales(LocaleList(locale)) }
            CompositionLocalProvider(LocalConfiguration provides config) { Text(homeGreeting(0L, viewModel)) }
        }
        composeRule.onNodeWithText("午安呀").assertExists()

        composeRule.runOnIdle { locale = Locale.forLanguageTag("en-GB") }
        composeRule.onNodeWithText("Lunch time").assertExists()

        composeRule.runOnIdle { locale = Locale.forLanguageTag("ja-JP") }
        composeRule.onNodeWithText("Lunch time").assertDoesNotExist()
        composeRule.onNodeWithText("午安呀").assertDoesNotExist()
    }

    @Test
    fun `no fresh answer keeps the built-in greeting`() {
        now = now.plusSeconds(60)
        home = null

        assertNull(viewModel.portalGreeting("zh-Hant-TW"))
    }
}
