package org.ntust.app.tigerduck.ui.screen.coursemoodle

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import dagger.hilt.internal.GeneratedComponent
import dagger.hilt.internal.GeneratedComponentManager
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.ui.component.SYNC_STATUS_DOT_TAG
import org.ntust.app.tigerduck.ui.haptics.Haptics
import org.ntust.app.tigerduck.ui.theme.TigerDuckAppTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * A course's Moodle list pulls to refresh as every other page does (tigerduck-app 8dee7619): the
 * pull fills a ring at the status dot in its bar, though the bar stays put above the list, and a
 * release when full refreshes, the dot spinning until the refresh ends.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = MoodleListPullTest.App::class, qualifiers = "w400dp-h800dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MoodleListPullTest {
    /** A plain Application, but for the haptic a full pull asks its preferences for. */
    class App : Application(), GeneratedComponentManager<Any> {
        private val component by lazy {
            object : Haptics.PrefsEntryPoint, GeneratedComponent {
                override fun appPreferences() = AppPreferences(this@App)
            }
        }

        override fun generatedComponent(): Any = component
    }

    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val density get() = composeRule.activity.resources.displayMetrics.density
    private fun text(id: Int) = composeRule.activity.getString(id)

    private var refreshes = 0
    private var held = CompletableDeferred<Unit>()

    private fun show(
        refresh: (suspend () -> Unit)? = { refreshes++; held.await() },
        load: MoodleLoad = MoodleLoad(),
    ) {
        composeRule.setContent {
            TigerDuckAppTheme(darkTheme = false) {
                MoodleListScaffold(title = "Grades", onBack = {}, moodlePath = null, load = load, refresh = refresh) { padding ->
                    LazyColumn(Modifier.fillMaxSize().padding(padding)) {
                        items(30) { Text("Row $it") }
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    /** A finger comes down on the list and drags it [distanceDp] down, still held. */
    private fun pullAndHold(distanceDp: Float) {
        composeRule.onRoot().performTouchInput {
            down(Offset(centerX, 200f * density))
            repeat(20) { moveBy(Offset(0f, distanceDp / 20 * density), delayMillis = 16) }
        }
        composeRule.waitForIdle()
    }

    private fun letGo() {
        composeRule.onRoot().performTouchInput { up() }
        composeRule.waitForIdle()
    }

    private fun slot() = composeRule.onNodeWithTag(SYNC_STATUS_DOT_TAG)

    /** Pixels of the dot's slot unlike its corner, which no ring reaches: whatever the dot drew. */
    private fun drawnInSlot(): Int {
        val pixels = slot().captureToImage().toPixelMap()
        val corner = pixels[0, 0]
        var found = 0
        for (y in 0 until pixels.height) for (x in 0 until pixels.width) {
            val p = pixels[x, y]
            if (abs(p.red - corner.red) + abs(p.green - corner.green) + abs(p.blue - corner.blue) > 0.1f) found++
        }
        return found
    }

    private val saysNothing = SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription)

    @Test
    fun `a pull fills a ring at the dot in the bar above the list`() {
        show()
        assertEquals("nothing at rest", 0, drawnInSlot())

        pullAndHold(distanceDp = 100f)

        assertTrue("the ring the pull fills", drawnInSlot() > 0)
        letGo()
    }

    @Test
    fun `a pull let go full refreshes, and the dot spins until the refresh ends`() {
        show()

        pullAndHold(distanceDp = 300f)
        letGo()

        assertEquals(1, refreshes)
        slot().assertContentDescriptionEquals(text(R.string.sync_status_syncing))

        held.complete(Unit)
        composeRule.waitForIdle()
        slot().assert(saysNothing)
    }

    @Test
    fun `a pull while the refresh runs says so, and starts nothing`() {
        show()
        pullAndHold(distanceDp = 300f)
        letGo()

        pullAndHold(distanceDp = 300f)
        composeRule.onNodeWithText(text(R.string.refreshing_message)).assertExists()
        letGo()

        assertEquals(1, refreshes)
        held.complete(Unit)
    }

    @Test
    fun `a pull while the list's feed refreshes on its own says so, and starts nothing`() {
        show(load = MoodleLoad(isRefreshing = true))

        pullAndHold(distanceDp = 300f)
        composeRule.onNodeWithText(text(R.string.refreshing_message)).assertExists()
        letGo()

        assertEquals(0, refreshes)
    }

    @Test
    fun `a list with no refresh has no dot`() {
        show(refresh = null)

        slot().assertDoesNotExist()
    }
}
