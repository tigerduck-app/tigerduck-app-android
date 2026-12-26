package org.ntust.app.tigerduck.ui.screen.home.snow

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.apphome.AppHomeStore
import org.ntust.app.tigerduck.util.JvmContext
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The gate on screen, as Home mounts it: a real [AppHomeStore] behind [HomeSnowViewModel] and
 * [homeSnowing], whose answer turns the snow on. The snow stops, the bank fading out and the fall
 * running out, once the stored answer turns stale,
 * at the next of Home's minute ticks, and comes and goes as an answer comes in, without waiting for
 * one; HomeSnowGateTest holds the rule itself.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class HomeSnowGateComposeTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var now = 1_797_811_200_000L
    private var answer = answerWith(snow = true) to "W/\"1\""

    private val client = OkHttpClient.Builder()
        .addInterceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("answer")
                .header("ETag", answer.second)
                .body(answer.first.toResponseBody("application/json".toMediaType()))
                .build()
        }
        .build()

    private val store = AppHomeStore(
        JvmContext().getSharedPreferences("app_home_gate", 0), client, { "https://api.example.test/v4" }, "4.2.0", { now },
    )
    private val gate = HomeSnowViewModel(store::fresh, store.revision, MutableStateFlow(false))

    /** Home's minute tick, which HomeScreen hands in as termClockVersion. */
    private var clock by mutableLongStateOf(0L)

    private fun show() {
        // The fall asks for every frame, so the clock moves only when a test moves it.
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                val snowing = homeSnowing(clock, gate)
                HomeSnowfall(onHome = true, snowing = snowing) { HomeWithSnowBank(snowing) { Text("The page") } }
            }
        }
        settle()
    }

    /** The bank's second to fade, and the just started fall's to run out: it ends once empty. */
    private fun runOut() = repeat(90) { composeRule.mainClock.advanceTimeBy(1_000) }

    private fun settle() {
        composeRule.waitForIdle()
        repeat(3) { composeRule.mainClock.advanceTimeByFrame() }
    }

    private fun refresh() {
        runBlocking { store.refresh() }
        settle()
    }

    private fun bank() = composeRule.onNodeWithTag(HomeSnowTags.BANK, useUnmergedTree = true)

    private fun fall() = composeRule.onNodeWithTag(HomeSnowTags.FALL, useUnmergedTree = true)

    @Test
    fun `the snow goes once the stored answer turns stale, at the next minute tick`() {
        refresh()
        show()
        bank().assertExists()
        fall().assertExists()

        now += SEVEN_DAYS
        composeRule.runOnUiThread { clock++ }
        settle()
        runOut()

        bank().assertDoesNotExist()
        fall().assertDoesNotExist()
    }

    @Test
    fun `the snow comes and goes as an answer comes in, without waiting for a tick`() {
        show()
        bank().assertDoesNotExist()

        refresh()
        bank().assertExists()
        fall().assertExists()

        answer = answerWith(snow = false) to "W/\"2\""
        refresh()
        runOut()
        bank().assertDoesNotExist()
        fall().assertDoesNotExist()
    }

    private companion object {
        const val SEVEN_DAYS = 7L * 24 * 60 * 60 * 1000

        fun answerWith(snow: Boolean) = """{"greetings":[],"icon_order":["TigerDuck"],"snow":$snow}"""
    }
}
