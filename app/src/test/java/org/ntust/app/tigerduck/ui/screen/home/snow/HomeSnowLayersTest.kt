package org.ntust.app.tigerduck.ui.screen.home.snow

import android.app.Application
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.ui.screen.home.HomeShell
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSensor
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

/**
 * The snow on screen, as the iPhone's HomeSnowfall.swift: a bank behind Home's content and a fall
 * over the app, neither of which TalkBack reads or a touch lands on. Remove animations stops the
 * fall and keeps the bank. The fall starts at the top and, once Home is left, runs out over the
 * next page; it and its tilt sensor run only while the app is started and flakes are in the air.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class HomeSnowLayersTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val app: Context get() = composeRule.activity.applicationContext
    private val sensors get() = shadowOf(app.getSystemService(SensorManager::class.java))

    private class Owner : LifecycleOwner {
        val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        override val lifecycle: Lifecycle get() = registry
    }

    private val owner = Owner()
    private var onHome by mutableStateOf(true)
    private var snowing by mutableStateOf(true)
    private var taps = 0

    @Before
    fun setUp() {
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        sensors.addSensor(ShadowSensor.newInstance(Sensor.TYPE_GRAVITY))
    }

    private fun show(snowing: Boolean, dark: Boolean = true) {
        this.snowing = snowing
        // The fall asks for every frame, so the clock moves only when a test moves it.
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner, LocalSnowRandom provides Random(SEED)) {
                MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                    Snowy(onHome, this.snowing) {
                        Box(Modifier.fillMaxSize()) {
                            Button(onClick = { taps++ }, modifier = Modifier.align(Alignment.Center)) { Text("Under the snow") }
                        }
                    }
                }
            }
        }
        frames()
    }

    /** The app as Home shows it: the fall over the whole, the bank behind the page. */
    @Composable
    private fun Snowy(onHome: Boolean, snowing: Boolean, content: @Composable () -> Unit) =
        HomeSnowfall(onHome, snowing) { HomeWithSnowBank(snowing, content) }

    /** Changes a state and lets the composition hear of it, before the clock is moved by hand. */
    private fun set(change: () -> Unit) {
        composeRule.runOnUiThread(change)
        composeRule.waitForIdle()
    }

    /** Long enough for the fall, which starts at the top, to have flakes well down the page. */
    private fun fallAWhile() = composeRule.mainClock.advanceTimeBy(8_000)

    private fun frames(count: Int = 3) = repeat(count) { composeRule.mainClock.advanceTimeByFrame() }

    /** Pixels of the fall that change over the next 30 frames, half a second; read on native graphics. */
    private fun fallMotion(): Int {
        val before = fall().captureToImage().toPixelMap()
        frames(count = 30)
        val after = fall().captureToImage().toPixelMap()
        var moved = 0
        for (y in 0 until before.height) for (x in 0 until before.width) if (before[x, y] != after[x, y]) moved++
        return moved
    }

    private fun bank() = composeRule.onNodeWithTag(HomeSnowTags.BANK, useUnmergedTree = true)

    private fun fall() = composeRule.onNodeWithTag(HomeSnowTags.FALL, useUnmergedTree = true)

    private val hidden = SemanticsMatcher.keyIsDefined(SemanticsProperties.HideFromAccessibility)

    @Test
    fun `while snowing, a bank behind the content and a fall over it, which TalkBack does not read`() {
        show(snowing = true)

        bank().assertExists().assert(hidden)
        fall().assertExists().assert(hidden)
        composeRule.onNodeWithText("Under the snow").assertExists()
    }

    @Test
    fun `a light page snows too`() {
        show(snowing = true, dark = false)

        bank().assertExists()
        fall().assertExists()
    }

    @Test
    fun `no snow, no bank and no fall`() {
        show(snowing = false)

        bank().assertDoesNotExist()
        fall().assertDoesNotExist()
        assertTrue("nothing watches the tilt", sensors.listeners.isEmpty())
    }

    @Test
    fun `remove animations stops the fall and keeps the bank`() {
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        show(snowing = true)

        bank().assertExists()
        fall().assertDoesNotExist()
        assertTrue("nothing watches the tilt", sensors.listeners.isEmpty())
    }

    @Test
    fun `animations removed while it snows take the fall away, and let go of what it watched`() {
        show(snowing = true)
        fallAWhile()
        fall().assertExists()
        assertEquals(1, sensors.listeners.size)

        val scale = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
        fun animate(scaleTo: Float) = set {
            Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, scaleTo)
            app.contentResolver.notifyChange(scale, null)
            shadowOf(Looper.getMainLooper()).idle()
        }
        animate(0f)
        frames()
        bank().assertExists()
        fall().assertDoesNotExist()
        assertTrue(sensors.listeners.isEmpty())
        assertTrue(powerSaveReceivers().isEmpty())

        animate(1f)
        frames()
        fall().assertExists()
    }

    @Test
    fun `a touch goes through the snow to the content`() {
        show(snowing = true)

        composeRule.onNodeWithText("Under the snow").performClick()
        frames()

        assertEquals(1, taps)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `the fall watches the tilt only while Home is started`() {
        show(snowing = true)
        fallAWhile()
        assertEquals("one listener while Home is on screen", 1, sensors.listeners.size)

        // Paused but still on screen, as Home beside another app in multi-window: it keeps falling.
        composeRule.runOnUiThread { owner.registry.currentState = Lifecycle.State.STARTED }
        frames()
        assertEquals("kept while Home is visible but paused", 1, sensors.listeners.size)
        assertEquals("and its battery saver receiver", 1, powerSaveReceivers().size)

        composeRule.runOnUiThread { owner.registry.currentState = Lifecycle.State.CREATED }
        frames()
        assertTrue("let go once Home leaves the screen or the app the foreground", sensors.listeners.isEmpty())
        assertTrue("its battery saver receiver too", powerSaveReceivers().isEmpty())
        assertEquals("and the fall stands still", 0, fallMotion())

        composeRule.runOnUiThread { owner.registry.currentState = Lifecycle.State.RESUMED }
        frames()
        assertEquals("taken again on a return, once", 1, sensors.listeners.size)
        assertEquals("one battery saver receiver again, not a second", 1, powerSaveReceivers().size)
    }

    /**
     * Paused but on screen, as Home beside another app in multi-window, the snow keeps falling, not
     * just its tag and sensor: the fall drawn half a second apart differs. Read from pixels, so on
     * Robolectric's native graphics.
     */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `paused but on screen, the snow keeps falling`() {
        show(snowing = true)
        composeRule.runOnUiThread { owner.registry.currentState = Lifecycle.State.STARTED }
        frames()
        fallAWhile()

        val moved = fallMotion()
        assertTrue("pixels the fall changed in half a second: $moved", moved > MOVING)
    }

    private fun powerSaveReceivers() =
        shadowOf(app as Application).getReceiversForIntent(Intent(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))

    /** Home started and never resumed, as a window in multi-window that has not had focus: it snows. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a Home started but not resumed already falls`() {
        owner.registry.currentState = Lifecycle.State.STARTED
        show(snowing = true)

        fall().assertExists()
        assertEquals("the tilt watched", 1, sensors.listeners.size)
        assertEquals("battery saver followed", 1, powerSaveReceivers().size)
        fallAWhile()
        val moved = fallMotion()
        assertTrue("pixels the fall changed in half a second: $moved", moved > MOVING)
    }

    /**
     * A split-screen divider dragged lays Home out at many sizes in a row: the fall follows each
     * size without letting go of its tilt sensor or its battery saver receiver and taking them again.
     */
    @Test
    fun `a new size keeps the fall's sensor and battery saver receiver`() {
        var width by mutableStateOf(400.dp)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    Box(Modifier.size(width, 600.dp)) { Snowy(onHome = true, snowing = true) { Text("The page") } }
                }
            }
        }
        frames()
        val listener = sensors.listeners.single()
        val saver = powerSaveReceivers().single()

        repeat(5) {
            composeRule.runOnUiThread { width -= 30.dp }
            frames()
        }

        fall().assertExists()
        assertSame("the sensor taken once", listener, sensors.listeners.single())
        assertSame("the receiver taken once", saver, powerSaveReceivers().single())
    }

    /** Pixels of the fall below its top [from] dp that a flake lies on. */
    private fun flakedBelow(from: Int): Int {
        val pixels = fall().captureToImage().toPixelMap()
        val top = (from * composeRule.activity.resources.displayMetrics.density).toInt()
        // A corner past the flakes' reach at the start: the page's own color.
        val page = pixels[0, pixels.height - 1]
        var flaked = 0
        for (y in top until pixels.height) for (x in 0 until pixels.width) if (pixels[x, y] != page) flaked++
        return flaked
    }

    @Test
    @Config(qualifiers = "w400dp-h800dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `the fall starts at the top, and runs on over the next page until its last flake is out`() {
        // No bank or content here, so only a flake changes a pixel.
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner, LocalSnowRandom provides Random(SEED)) {
                MaterialTheme(colorScheme = darkColorScheme()) { HomeSnowfall(onHome, snowing = true) { Box(Modifier.fillMaxSize()) } }
            }
        }
        composeRule.mainClock.advanceTimeBy(2_000)
        assertEquals("no flake down the page yet", 0, flakedBelow(from = 300))
        composeRule.mainClock.advanceTimeBy(20_000)
        assertTrue(flakedBelow(from = 300) > 200)

        set { onHome = false }
        composeRule.mainClock.advanceTimeBy(3_000)
        assertTrue("still falling over the next page", flakedBelow(from = 300) > 200)
        assertEquals("its tilt still watched", 1, sensors.listeners.size)

        repeat(90) { composeRule.mainClock.advanceTimeBy(1_000) }
        fall().assertDoesNotExist()
        assertTrue("nothing watched with no flake in the air", sensors.listeners.isEmpty())
        assertTrue(powerSaveReceivers().isEmpty())

        set { onHome = true }
        frames(5)
        fall().assertExists()
        assertEquals("watched again back on Home", 1, sensors.listeners.size)
    }

    @Test
    fun `back on Home before the fall runs out, it goes on as one`() {
        show(snowing = true)
        fallAWhile()
        val listener = sensors.listeners.single()
        set { onHome = false }
        composeRule.mainClock.advanceTimeBy(2_000)
        set { onHome = true }
        repeat(90) { composeRule.mainClock.advanceTimeBy(1_000) }

        fall().assertExists()
        assertSame(listener, sensors.listeners.single())
    }

    @Test
    fun `off Home from the start, there is no fall`() {
        onHome = false
        show(snowing = true)

        fall().assertDoesNotExist()
        assertTrue(sensors.listeners.isEmpty())
    }

    @Test
    fun `Home's shell has the bank while told it snows, around its page, fading in and out`() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    HomeShell(
                        greeting = "Good evening",
                        isEditing = false,
                        isLoading = false,
                        syncedAtMs = null,
                        onAdd = {},
                        onDone = {},
                        snackbarHost = {},
                        snowing = snowing,
                    ) { padding -> Text("The page", Modifier.padding(padding)) }
                }
            }
        }
        frames()
        bank().assertExists()
        composeRule.onNodeWithText("The page").assertExists()

        composeRule.mainClock.advanceTimeBy(1_500)
        set { snowing = false }
        composeRule.mainClock.advanceTimeBy(500)
        bank().assertExists()
        composeRule.mainClock.advanceTimeBy(1_000)
        bank().assertDoesNotExist()
        composeRule.onNodeWithText("The page").assertExists()
    }

    @Test
    fun `a phone with no tilt sensor still snows`() {
        sensors.removeSensor(app.getSystemService(SensorManager::class.java).getDefaultSensor(Sensor.TYPE_GRAVITY))
        show(snowing = true)

        fall().assertExists()
        assertFalse(sensors.listeners.isNotEmpty())
    }

    private companion object {
        /** The flakes' seed, so the pixels a frame changes are the same at every run. */
        const val SEED = 957

        /**
         * Changed pixels that show the fall moving. The seed changes well more in half a second, and a
         * still fall none.
         */
        const val MOVING = 2_000
    }
}
