package org.ntust.app.tigerduck.ui.screen.files

import android.graphics.Bitmap
import android.media.AudioManager
import android.widget.ImageView
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.swipe
import java.io.ByteArrayOutputStream
import android.app.Application
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.junit.Assert.assertNotSame
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.core.net.toUri
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.preferences.TextFileOptions
import org.ntust.app.tigerduck.files.ViewerKind
import org.ntust.app.tigerduck.ui.theme.TigerDuckAppTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A file swiped away from and back to is as it was left. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class FileViewerReturnTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val folder = TemporaryFolder()

    private fun file(name: String, kind: ViewerKind, bytes: ByteArray) =
        ViewedFile(File(folder.root, name).apply { writeBytes(bytes) }.toUri(), "application/octet-stream", name, kind)

    /** A hundred seconds of silence. */
    private val sound by lazy {
        val samples = 100 * 8_000
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()).putInt(36 + samples * 2).put("WAVEfmt ".toByteArray())
            putInt(16).putShort(1).putShort(1).putInt(8_000).putInt(16_000).putShort(2).putShort(16)
            put("data".toByteArray()).putInt(samples * 2)
        }
        file("sound.wav", ViewerKind.AUDIO, header.array() + ByteArray(samples * 2))
    }
    private val code by lazy { file("main.c", ViewerKind.CODE, (1..500).joinToString("\n") { "line$it;" }.toByteArray()) }
    private val notes by lazy { file("notes.c", ViewerKind.CODE, "only;".toByteArray()) }

    private fun show(vararg files: ViewedFile) {
        composeRule.setContent {
            TigerDuckAppTheme(darkTheme = false) {
                FilePager(files.toList(), opened = files[0]) { file, isShown ->
                    FileViewerScreen(file, browserPreference = "", onBack = {}, onShare = {}, onOpenElsewhere = {}, isShown = isShown)
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun swipe(left: Boolean) {
        composeRule.onNodeWithTag(FILE_PAGER_TAG).performTouchInput { if (left) swipeLeft() else swipeRight() }
        composeRule.waitForIdle()
    }

    private fun View.playerView(): PlayerView? = when (this) {
        is PlayerView -> this
        is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).playerView() }
        else -> null
    }

    private fun player(): Player? = composeRule.runOnUiThread { composeRule.activity.window.decorView.playerView()?.player }

    private fun awaitText(text: String) = composeRule.waitUntil(5_000) {
        composeRule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    }

    @Test
    fun `a sound left paused stands where it was left, at its speed, paused`() {
        show(sound, notes)
        val first = player()!!
        composeRule.runOnUiThread {
            assertTrue("it plays as it opens", first.playWhenReady)
            first.pause()
            first.seekTo(40_000)
            first.setPlaybackSpeed(1.5f)
        }

        swipe(left = true)
        awaitText("only;")
        assertNull("nothing plays out of sight", player())
        swipe(left = false)

        val again = player()!!
        composeRule.runOnUiThread {
            assertEquals(40_000.0, again.currentPosition.toDouble(), 100.0)
            assertEquals(1.5f, again.playbackParameters.speed)
            assertFalse(again.playWhenReady)
        }
    }

    @Test
    fun `a sound left playing was paused as it went, and waits to be played on from there`() {
        show(sound, notes)
        val first = player()!!
        // Held as by a phone call, still meant to play: left alone, the sound is over in no time here.
        val audio = shadowOf(composeRule.activity.getSystemService(AudioManager::class.java))
        composeRule.waitUntil(5_000) { audio.lastAudioFocusRequest != null }
        composeRule.runOnUiThread { audio.lastAudioFocusRequest.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) }
        composeRule.waitForIdle()
        composeRule.runOnUiThread {
            first.seekTo(40_000)
            assertTrue(first.playWhenReady)
        }

        swipe(left = true)
        awaitText("only;")
        swipe(left = false)

        val again = player()!!
        composeRule.runOnUiThread {
            assertEquals(40_000, again.currentPosition)
            assertFalse(again.playWhenReady)
        }
    }

    @Test
    fun `a sound swiped to for the first time plays once the swipe has ended on it`() {
        show(notes, sound)
        assertNull(player())
        swipe(left = true)
        composeRule.runOnUiThread { assertTrue(player()!!.playWhenReady) }
    }

    @Test
    fun `a player made for a page not shown yet plays once it is, and waits once it was left`() {
        var isShown by mutableStateOf(false)
        composeRule.setContent { MediaViewer(sound.uri, audio = true, isShown) {} }
        fun plays(shown: Boolean): Boolean {
            isShown = shown
            composeRule.waitForIdle()
            return player()!!.let { composeRule.runOnUiThread { it.playWhenReady } }
        }
        val audio = shadowOf(composeRule.activity.getSystemService(AudioManager::class.java))
        assertFalse("it plays off screen", plays(shown = false))
        assertNull("a page passing by takes the sound", audio.lastAudioFocusRequest)
        assertTrue(plays(shown = true))
        composeRule.waitUntil(5_000) { audio.lastAudioFocusRequest != null }
        assertFalse(plays(shown = false))
        assertFalse(plays(shown = true))
    }

    @Test
    fun `a code file is at the line it was left at`() {
        show(code, notes)
        awaitText("line1;")
        composeRule.onNode(hasScrollToIndexAction() and hasTestTag(FILE_PAGER_TAG).not()).performScrollToIndex(300)
        composeRule.onNodeWithText("line301;").assertExists()

        swipe(left = true)
        awaitText("only;")
        swipe(left = false)
        awaitText("line301;")
    }

    @Test
    fun `a file that is no text after all opens another app only once it is the one shown`() {
        val binary = file("data.c", ViewerKind.CODE, ByteArray(64))
        var isShown by mutableStateOf(false)
        val opened = mutableListOf<String>()
        composeRule.setContent {
            Column {
                Box(Modifier.weight(1f)) { TextViewer(binary, TextFileOptions(), isShown, onFailed = {}) { opened += "passed by" } }
                // Its read starts after the other's: that one not done yet could only hide a failure.
                Box(Modifier.weight(1f)) { TextViewer(binary, TextFileOptions(), isShown = true, onFailed = {}) { opened += "shown" } }
            }
        }
        composeRule.waitUntil(5_000) { "shown" in opened }
        composeRule.waitForIdle()
        assertEquals(listOf("shown"), opened)

        isShown = true
        composeRule.waitForIdle()
        composeRule.waitUntil(5_000) { opened.size > 1 }
        assertEquals(listOf("shown", "passed by"), opened)
    }

    /** The screen made again, for a new font size say: stopped, saved, and started from what was saved. */
    @Test
    fun `a sound that played when the screen was made again plays on from there`() {
        val app = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        }
        var registry by mutableStateOf(SaveableStateRegistry(null) { true })
        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides app, LocalSaveableStateRegistry provides registry) {
                key(registry) { MediaViewer(sound.uri, audio = true) {} }
            }
        }
        composeRule.waitForIdle()
        val first = player()!!
        composeRule.runOnUiThread {
            first.seekTo(40_000)
            app.lifecycle.currentState = Lifecycle.State.CREATED
            assertFalse("it plays on in the background", first.playWhenReady)
            val saved = registry.performSave()
            app.lifecycle.currentState = Lifecycle.State.RESUMED
            registry = SaveableStateRegistry(saved) { true }
        }
        composeRule.waitForIdle()

        val again = player()!!
        assertNotSame(first, again)
        composeRule.runOnUiThread {
            assertTrue(again.playWhenReady)
            assertTrue("${again.currentPosition}", again.currentPosition >= 40_000)
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a picture zoomed in is not swiped away from over its name`() {
        val png = ByteArrayOutputStream().also {
            Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        show(file("photo.png", ViewerKind.IMAGE, png), notes)
        composeRule.waitUntil(5_000) { composeRule.runOnUiThread { composeRule.activity.window.decorView.picture()?.drawable != null } }

        fun swipeOverName() {
            composeRule.onNodeWithTag(FILE_PAGER_TAG).performTouchInput {
                swipe(Offset(width * 0.7f, height * 0.04f), Offset(width * 0.05f, height * 0.04f), 150)
            }
            composeRule.waitForIdle()
        }
        composeRule.onNodeWithTag(FILE_PAGER_TAG).performTouchInput { doubleClick(center) }
        composeRule.waitForIdle()
        swipeOverName()
        composeRule.onNodeWithText("photo.png").assertIsDisplayed()

        composeRule.onNodeWithTag(FILE_PAGER_TAG).performTouchInput { doubleClick(center) }
        composeRule.waitForIdle()
        swipeOverName()
        awaitText("only;")
    }

    private fun View.picture(): ImageView? = when (this) {
        is ImageView -> this
        is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).picture() }
        else -> null
    }
}
