package org.ntust.app.tigerduck.ui.screen.home

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
    private var languageTag = "zh-Hant-TW"
    private val revision = MutableStateFlow(0L)

    private fun home() = AppHome(
        iconOrder = emptyList(),
        greetings = listOf(GreetingRule(1, "12:00", "13:00", emptyList(), null, null, 1, "午安呀", "Lunch time")),
        body = "{}",
        fetchedAtMs = 0L,
    )

    private val viewModel = HomeGreetingViewModel({ home }, revision, { "device-1" }, { languageTag }, { now })

    private fun text(id: Int) = composeRule.activity.getString(id)

    @Test
    fun `the portal's greeting shows only inside its window, read again at each minute tick`() {
        var version by mutableLongStateOf(0L)
        composeRule.setContent { Text(homeGreeting(version, viewModel)) }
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
        composeRule.setContent { Text(homeGreeting(0L, viewModel)) }
        composeRule.onNodeWithText("午安呀").assertDoesNotExist()

        home = home()
        revision.value++
        composeRule.onNodeWithText("午安呀").assertExists()
    }

    @Test
    fun `English shows the English text, and a language with none the built-in greeting`() {
        now = now.plusSeconds(60)
        languageTag = "en-GB"
        assertEquals("Lunch time", viewModel.portalGreeting())
        languageTag = "yue-HK"
        assertEquals("午安呀", viewModel.portalGreeting())
        languageTag = "ja-JP"
        assertNull(viewModel.portalGreeting())

        composeRule.setContent { Text(homeGreeting(0L, viewModel)) }
        composeRule.onNodeWithText(text(R.string.greeting_afternoon)).assertExists()
    }

    @Test
    fun `no fresh answer keeps the built-in greeting`() {
        now = now.plusSeconds(60)
        home = null

        assertNull(viewModel.portalGreeting())
    }
}
