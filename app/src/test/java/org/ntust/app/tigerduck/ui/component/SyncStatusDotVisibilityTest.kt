package org.ntust.app.tigerduck.ui.component

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.School
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * What the header's dot shows (#882): nothing while all is well or nothing is known, the spinner
 * while loading or retrying, and red once every attempt failed, which alone opens the details. A
 * pull still draws its ring around the dot, which fades in with it. Read back from pixels.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h800dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SyncStatusDotVisibilityTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun text(id: Int) = composeRule.activity.getString(id)

    private val status = mutableStateOf(ServerStatus.OK)
    private val loading = mutableStateOf(false)
    private val pull = mutableFloatStateOf(0f)

    @After
    fun tearDown() {
        ServerStatusTracker.setSignedIn(false)
        ServerStatusTracker.reset()
    }

    private fun show(
        status: MutableState<ServerStatus> = this.status,
        loading: MutableState<Boolean> = this.loading,
        pull: MutableFloatState = this.pull,
    ) {
        composeRule.setContent {
            MaterialTheme(colorScheme = lightColorScheme(background = Color.White, surface = Color.White)) {
                CompositionLocalProvider(LocalPullProgress provides pull) {
                    Box(Modifier.size(60.dp).background(Color.White)) {
                        SyncStatusDot(
                            status = status.value,
                            label = "School",
                            icon = Icons.Filled.School,
                            text = "state",
                            isLoading = loading.value,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    /** Pixels that are not the white page: whatever the dot, the spinner or the ring drew. */
    private fun drawn(): Int {
        val pixels = composeRule.onRoot().captureToImage().toPixelMap()
        var found = 0
        for (y in 0 until pixels.height) for (x in 0 until pixels.width) {
            val p = pixels[x, y]
            if (p.red < 0.97f || p.green < 0.97f || p.blue < 0.97f) found++
        }
        return found
    }

    /** Pixels red enough to be the failed dot, faded at rest or not. */
    private fun red(): Int {
        val pixels = composeRule.onRoot().captureToImage().toPixelMap()
        var found = 0
        for (y in 0 until pixels.height) for (x in 0 until pixels.width) {
            val p = pixels[x, y]
            if (p.red > 0.9f && p.green < 0.8f && p.blue < 0.8f) found++
        }
        return found
    }

    private fun slot() = composeRule.onNodeWithTag(SYNC_STATUS_DOT_TAG)

    private val saysNothing = SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription)

    @Test
    fun `all well at rest shows nothing, says nothing and takes no tap`() {
        show()

        assertEquals(0, drawn())
        slot().assert(saysNothing).assertHasNoClickAction()
    }

    @Test
    fun `nothing known yet shows nothing either`() {
        status.value = ServerStatus.UNKNOWN
        show()

        assertEquals(0, drawn())
        slot().assert(saysNothing).assertHasNoClickAction()
    }

    @Test
    fun `the hidden dot keeps its slot, so nothing beside it moves`() {
        show()

        slot().assertWidthIsEqualTo(28.dp).assertHeightIsEqualTo(28.dp)
    }

    @Test
    fun `a load shows the spinner and says it is syncing`() {
        loading.value = true
        show()

        assertTrue(drawn() > 0)
        slot().assertContentDescriptionEquals(text(R.string.sync_status_syncing))
    }

    @Test
    fun `after a load that went well the spinner fades out and no dot stays`() {
        loading.value = true
        show()
        assertTrue(drawn() > 0)

        loading.value = false
        composeRule.waitForIdle()

        assertEquals(0, drawn())
        slot().assert(saysNothing).assertHasNoClickAction()
    }

    @Test
    fun `a failure shows the red dot, says so, and alone opens the details`() {
        status.value = ServerStatus.FAILED
        show()

        assertTrue(red() > 0)
        slot().assertContentDescriptionEquals(text(R.string.sync_status_failed)).assertHasClickAction()
        slot().performClick()
        composeRule.onNodeWithText("School").assertExists()
    }

    @Test
    fun `a pull fades the hidden dot in with its ring, and a pull let go short fades it out`() {
        show()

        pull.floatValue = 0.01f
        composeRule.waitForIdle()
        assertEquals("below the ring's first speck nothing shows", 0, drawn())

        pull.floatValue = 0.4f
        composeRule.waitForIdle()
        val partWay = drawn()
        assertTrue(partWay > 0)

        pull.floatValue = 1f
        composeRule.waitForIdle()
        assertTrue("the dot and ring grow with the pull", drawn() > partWay)

        pull.floatValue = 0f
        composeRule.waitForIdle()
        assertEquals(0, drawn())
        slot().assert(saysNothing).assertHasNoClickAction()
    }

    @Test
    fun `a pull on the red dot draws its ring around it, as before`() {
        status.value = ServerStatus.FAILED
        show()
        val dotAlone = red()

        pull.floatValue = 1f
        composeRule.waitForIdle()

        assertTrue(red() > dotAlone)
    }

    @Test
    fun `a source retrying spins its page's dot, and it hides again when the retry lands`() {
        ServerStatusTracker.setSignedIn(true)
        ServerStatusTracker.set(ServerStatus.OK, ServerKind.MOODLE)
        composeRule.setContent {
            MaterialTheme(colorScheme = lightColorScheme(background = Color.White, surface = Color.White)) {
                Box(Modifier.size(60.dp).background(Color.White)) {
                    SyncStatusDot(servers = listOf(ServerKind.MOODLE), isLoading = false)
                }
            }
        }
        composeRule.waitForIdle()
        slot().assert(saysNothing)

        ServerStatusTracker.retryStarted(ServerKind.MOODLE)
        composeRule.waitForIdle()
        slot().assertContentDescriptionEquals(text(R.string.sync_status_syncing))

        ServerStatusTracker.retryEnded(ServerKind.MOODLE)
        composeRule.waitForIdle()
        assertEquals(0, drawn())
        slot().assert(saysNothing)
    }
}
