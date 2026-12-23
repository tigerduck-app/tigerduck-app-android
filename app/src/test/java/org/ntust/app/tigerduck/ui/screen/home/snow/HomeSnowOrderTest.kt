package org.ntust.app.tigerduck.ui.screen.home.snow

import android.app.Application
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.random.Random

/**
 * The snow's layers in their order, read back from pixels where they overlap Home's content: the
 * bank behind it, as the iPhone's background, and the fall over it, as its overlay. The content is
 * an opaque magenta over the left half of the page, a color neither the bank nor a flake has.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeSnowOrderTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val page = Color(0xFF000080)
    private val content = Color(0xFFFF00FF)

    private fun show(animations: Boolean): PixelMap {
        val resolver = composeRule.activity.contentResolver
        Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, if (animations) 1f else 0f)
        // The fall asks for every frame, so the clock moves only when the test moves it.
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalSnowRandom provides Random(SEED)) {
                MaterialTheme(colorScheme = darkColorScheme(background = page)) {
                    Box(Modifier.fillMaxSize().background(page)) {
                        HomeSnowfall(onHome = true, snowing = true) {
                            HomeWithSnowBank(snowing = true) { Box(Modifier.fillMaxHeight().fillMaxWidth(0.5f).background(content)) }
                        }
                    }
                }
            }
        }
        // Past the bank's second to fade in, and long enough for the fall, from the top, to come down.
        composeRule.mainClock.advanceTimeBy(FALLEN_MILLIS)
        return composeRule.onRoot().captureToImage().toPixelMap()
    }

    /** The bottom 60 dp, where the front mounds, at 68 dp and up, cover the whole width. */
    private fun PixelMap.bankRows() = (height - 60 * density()) until height

    private fun density() = composeRule.activity.resources.displayMetrics.density.toInt()

    @Test
    fun `the bank is drawn behind Home's content`() {
        // No fall, so no flake lands on a pixel read here.
        val pixels = show(animations = false)
        val left = listOf(pixels.width / 10, pixels.width / 4, pixels.width * 2 / 5)
        val right = listOf(pixels.width * 3 / 5, pixels.width * 3 / 4, pixels.width * 9 / 10)

        for (y in pixels.bankRows() step 7) {
            left.forEach { x -> assertEquals("content over the bank at $x, $y", content, pixels[x, y]) }
            right.forEach { x -> assertNotEquals("the bank, not the page, at $x, $y", page, pixels[x, y]) }
        }
    }

    @Test
    fun `the fall is drawn over Home's content`() {
        val pixels = show(animations = true)

        // Above the bank's box (112 dp and 24 dp of room for its shadow), only a flake changes a pixel.
        var flaked = 0
        for (y in 0 until pixels.height - 136 * density()) for (x in 0 until pixels.width / 2) if (pixels[x, y] != content) flaked++

        assertTrue("pixels of the content a flake lies over: $flaked", flaked > FLAKED)
    }

    private companion object {
        const val FALLEN_MILLIS = 8_000L

        /** The flakes' seed, so the pixels they cover are the same at every run. */
        const val SEED = 957

        /** Pixels of the content flakes lie over: the seed's flakes cover well more, a fall behind it none. */
        const val FLAKED = 1_000
    }
}
