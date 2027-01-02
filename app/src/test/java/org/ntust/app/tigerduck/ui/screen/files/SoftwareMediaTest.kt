package org.ntust.app.tigerduck.ui.screen.files

import android.app.Application
import android.media.AudioManager
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.core.net.toUri
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The software player comes a while after its page, which may have been swiped away from or to by then. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SoftwareMediaTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val decoder = SoftwarePlayerTest.FakeDecoder()
    private val audio = shadowOf(RuntimeEnvironment.getApplication().getSystemService(AudioManager::class.java))

    /** Each time the decoder was told to play: whether the phone's sound had been asked for. */
    private val soundAsked = mutableListOf<Boolean>()
    private val listening = object : SoftwareDecoder by decoder {
        override fun open(atMs: Long, playing: Boolean) {
            if (playing) soundAsked += audio.lastAudioFocusRequest != null
            decoder.open(atMs, playing)
        }

        override fun play() {
            soundAsked += audio.lastAudioFocusRequest != null
            decoder.play()
        }
    }
    private val isMade = CountDownLatch(1)
    private var isShown by mutableStateOf(true)

    private fun show(shown: Boolean) {
        isShown = shown
        composeRule.setContent {
            val made = { isMade.await(10, TimeUnit.SECONDS); listening }
            SoftwareMedia("content://files/a".toUri(), audio = true, isShown, remember { Resume(0L, true) }, open = { _, _ -> made() }) {
                throw AssertionError(it.toString())
            }
        }
        composeRule.waitForIdle()
    }

    @After
    fun letGo() = isMade.countDown()

    private fun swipe(shown: Boolean) {
        isShown = shown
        composeRule.waitForIdle()
    }

    private fun View.playerView(): PlayerView? = when (this) {
        is PlayerView -> this
        is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).playerView() }
        else -> null
    }

    private fun player(): Player? = composeRule.runOnUiThread { composeRule.activity.window.decorView.playerView()?.player }

    private fun finishMaking() {
        assertNull(player())
        isMade.countDown()
        composeRule.waitUntil(5_000) { player() != null }
        composeRule.waitForIdle()
    }

    private fun plays(): Boolean = player()!!.let { composeRule.runOnUiThread { it.playWhenReady } }

    @Test
    fun `one that comes to the page shown plays, without having stood paused`() {
        show(true)
        finishMaking()
        assertTrue(plays())
        assertEquals(listOf("rate 1.0", "open 0 playing"), decoder.told.filter { !it.startsWith("show") })
    }

    @Test
    fun `one that comes after its page was swiped away from stays paused, also once back`() {
        show(true)
        swipe(false)
        finishMaking()
        assertFalse("it plays off screen", plays())
        assertTrue("${decoder.told}", "open 0 paused" in decoder.told)

        swipe(true)
        assertFalse(plays())
    }

    @Test
    fun `one that comes to a page not shown yet plays once it is`() {
        show(false)
        finishMaking()
        assertFalse("it plays off screen", plays())

        swipe(true)
        assertTrue(plays())

        swipe(false)
        assertFalse(plays())
        swipe(true)
        assertFalse("a page come back to waits to be played", plays())
    }

    @Test
    fun `the phone's sound is left to others until the page is shown, and asked for before it plays`() {
        show(false)
        finishMaking()
        assertNull("a page passing by takes the sound", audio.lastAudioFocusRequest)

        swipe(true)
        assertEquals(listOf(true), soundAsked)

        swipe(false)
        assertNotNull("a page left keeps the sound", audio.lastAbandonedAudioFocusRequest)
    }

    @Test
    fun `refused the sound as its page is shown, during a call, it stays paused`() {
        audio.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        show(false)
        finishMaking()
        swipe(true)
        assertFalse(plays())
        assertEquals(emptyList<Boolean>(), soundAsked)
    }

    @Test
    fun `a page shown by the time it comes plays`() {
        show(false)
        swipe(true)
        finishMaking()
        assertTrue(plays())
    }
}
