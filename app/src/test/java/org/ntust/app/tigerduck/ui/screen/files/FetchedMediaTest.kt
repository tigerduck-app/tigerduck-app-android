package org.ntust.app.tigerduck.ui.screen.files

import android.app.Application
import android.media.AudioManager
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.Player
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.files.DecoderInstaller.Step
import org.ntust.app.tigerduck.files.ViewerKind
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** A file whose decoder is yet to be fetched, among the files a swipe goes to. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class FetchedMediaTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val store = FakeDecoderInstaller()

    /** Until this, libVLC is still at opening the file. */
    private var isOpened = CountDownLatch(0)
    private val audio = shadowOf(RuntimeEnvironment.getApplication().getSystemService(AudioManager::class.java))
    private val app = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
    }

    private fun viewed(name: String, kind: ViewerKind) = ViewedFile("content://files/$name".toUri(), "application/octet-stream", name, kind)
    private val film = viewed("film.mkv", ViewerKind.AUDIO)
    private val notes = viewed("notes.pdf", ViewerKind.PDF)
    private val more = viewed("more.pdf", ViewerKind.PDF)

    @Composable
    private fun Film(isShown: Boolean) {
        val resume = rememberSaveable(saver = Resume.Saver) { Resume(4_000, true) }
        FetchedMedia(
            film.uri, audio = true, isShown, resume, store, onOpenElsewhere = {},
            available = { store.loadable }, open = { _, _ -> isOpened.await(10, TimeUnit.SECONDS); SoftwarePlayerTest.FakeDecoder() },
        ) { throw AssertionError(it.toString()) }
    }

    private fun show(vararg files: ViewedFile) {
        composeRule.setContent {
            FilePager(files.toList(), opened = files[0]) { file, isShown ->
                if (file == film) Film(isShown) else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(file.name) }
            }
        }
        composeRule.waitForIdle()
    }

    private val pager get() = composeRule.onNodeWithTag(FILE_PAGER_TAG)

    private fun swipe(left: Boolean) {
        pager.performTouchInput { if (left) swipeLeft() else swipeRight() }
        composeRule.waitForIdle()
    }

    /** A little of the next file comes in, or of the one before, [then], and goes again. */
    private fun peek(next: Boolean = true, then: () -> Unit = {}) {
        pager.performTouchInput {
            down(center)
            repeat(10) { moveBy(Offset(width * if (next) -0.02f else 0.02f, 0f), delayMillis = 50) }
        }
        settle()
        then()
        pager.performTouchInput { advanceEventTime(500); up() }
        composeRule.waitForIdle()
    }

    /** What a page does off the main thread, which Compose does not wait for, is done too. */
    private fun settle() = repeat(20) {
        composeRule.waitForIdle()
        Thread.sleep(5)
    }

    private fun text(id: Int) = composeRule.activity.getString(id)
    private fun await(id: Int) = composeRule.waitUntil(5_000) { runCatching { composeRule.onNodeWithText(text(id)).assertIsDisplayed() }.isSuccess }

    private fun tapDownload() {
        await(R.string.file_viewer_decoder_download)
        composeRule.onNodeWithText(text(R.string.file_viewer_decoder_download)).performClick()
        composeRule.waitUntil(5_000) { "install" in store.told }
        store.say(Step.Running(5, 20))
        await(R.string.browser_download_cancel)
    }

    private fun player(): Player? = composeRule.runOnUiThread { composeRule.activity.shownPlayer }

    /** Whether the player plays, once there is one. */
    private fun plays(): Boolean {
        composeRule.waitUntil(5_000) { player() != null }
        composeRule.waitForIdle()
        return player()!!.let { composeRule.runOnUiThread { it.playWhenReady } }
    }

    private fun assertOpenAndPaused() {
        assertFalse(plays())
        assertNull(audio.lastAudioFocusRequest)
    }

    private fun finish() = store.say(Step.Installed)

    @Test
    fun `a file a swipe only passes by goes to no store, and hides nothing of the one being read`() {
        store.say(Step.Running(5, 20))
        show(notes, film)
        peek {
            composeRule.onNodeWithText("notes.pdf").assertIsDisplayed()
            composeRule.onNodeWithText(text(R.string.browser_download_cancel)).assertDoesNotExist()
        }
        assertEquals(0, store.looked)
        assertEquals(emptyList<String>(), store.told)

        swipe(left = true)
        await(R.string.browser_download_cancel)
        assertEquals("the one shown shows the download", emptyList<String>(), store.told)
    }

    @Test
    fun `a file swiped to asks once, and starts nothing by itself`() {
        show(notes, film)
        peek { composeRule.onNodeWithText(text(R.string.file_viewer_decoder_download)).assertDoesNotExist() }
        assertEquals(0, store.looked)
        swipe(left = true)
        await(R.string.file_viewer_decoder_download)
        assertEquals(1, store.looked)
        assertEquals(emptyList<String>(), store.told)
    }

    @Test
    fun `a download goes on as its page is swiped away, and plays the file it ends on`() {
        show(film, notes, more)
        tapDownload()
        swipe(left = true)
        composeRule.onNodeWithText("notes.pdf").assertIsDisplayed()
        swipe(left = true)
        assertEquals("nothing stopped it", listOf("install"), store.told)
        val looked = store.looked

        swipe(left = false)
        peek(next = false)
        assertEquals("passing by, it is not looked for", looked, store.looked)
        swipe(left = false)
        await(R.string.browser_download_cancel)
        assertNull("nothing to hear yet", audio.lastAudioFocusRequest)
        finish()

        assertTrue(plays())
        assertNotNull("it has the phone's sound", audio.lastAudioFocusRequest)
        composeRule.runOnUiThread { assertEquals(4_000, player()!!.currentPosition) }
        assertEquals(listOf("install"), store.told)
    }

    @Test
    fun `a download that ended while another file was read plays nothing, there or back on its page`() {
        show(film, notes)
        tapDownload()
        swipe(left = true)
        finish()
        settle()
        assertNull(player())

        swipe(left = false)
        assertOpenAndPaused()
    }

    private var isShown by mutableStateOf(true)

    private fun turn(shown: Boolean) {
        isShown = shown
        composeRule.waitForIdle()
    }

    private val restoration by lazy { StateRestorationTester(composeRule) }

    private fun showAlone() = restoration.setContent {
        CompositionLocalProvider(LocalLifecycleOwner provides app) { Film(isShown) }
    }

    /** The screen made again from what it saved. */
    private fun makeAgain() = restoration.emulateSavedInstanceStateRestore()

    @Test
    fun `a download that ends on a page on its way out plays nothing`() {
        showAlone()
        tapDownload()
        turn(shown = false)
        finish()
        assertFalse(plays())
        turn(shown = true)
        assertOpenAndPaused()
    }

    @Test
    fun `Play's question waits for the page to be shown`() {
        showAlone()
        tapDownload()
        turn(shown = false)
        store.say(Step.NeedsConsent)
        settle()
        assertFalse("consent" in store.told)
        turn(shown = true)
        composeRule.waitUntil(5_000) { "consent" in store.told }
    }

    private fun app(state: Lifecycle.State) = composeRule.runOnUiThread { app.lifecycle.currentState = state }

    @Test
    fun `a download that ended while the app was away plays nothing on the way back`() {
        showAlone()
        tapDownload()
        app(Lifecycle.State.CREATED)
        finish()
        settle()
        app(Lifecycle.State.RESUMED)
        assertOpenAndPaused()
    }

    /** As [app], but the real activity's, which Compose itself stops drawing for. */
    private fun activity(state: Lifecycle.State) {
        composeRule.activityRule.scenario.moveToState(state)
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** As [settle], with no frame drawn: what the page does by itself goes on without. */
    private fun settleUndrawn() = repeat(20) {
        shadowOf(Looper.getMainLooper()).idle()
        composeRule.mainClock.scheduler.runCurrent()
        Thread.sleep(5)
    }

    @Test
    fun `it is open and paused on the way back from Home, or from a screen turned off`() {
        composeRule.setContent { Film(isShown = true) }
        tapDownload()
        activity(Lifecycle.State.CREATED)
        finish()
        settleUndrawn()
        assertTrue(store.loadable)
        activity(Lifecycle.State.RESUMED)
        assertOpenAndPaused()
        composeRule.onNodeWithText(text(R.string.file_viewer_decoder_download)).assertDoesNotExist()
        assertEquals("nothing more was asked of the store", listOf("install"), store.told)
    }

    @Test
    fun `a download that ended just as the screen turned off plays nothing on the way back`() {
        showAlone()
        tapDownload()
        // It ends, and no frame is drawn any more that would have made its player.
        composeRule.mainClock.autoAdvance = false
        finish()
        settleUndrawn()
        assertTrue(store.loadable)
        app(Lifecycle.State.CREATED)
        app(Lifecycle.State.RESUMED)
        composeRule.mainClock.autoAdvance = true
        assertOpenAndPaused()
    }

    /** A sheet over the page, or Play's own question: the page is seen under it, and not in front. */
    private fun cover() = app(Lifecycle.State.STARTED)

    @Test
    fun `a download that ends under the share sheet plays nothing, nor once it is gone`() {
        showAlone()
        tapDownload()
        cover()
        finish()
        assertOpenAndPaused()
        app(Lifecycle.State.RESUMED)
        assertOpenAndPaused()
    }

    @Test
    fun `a download that ends under the share sheet plays nothing, though the sheet is gone before the file is open`() {
        isOpened = CountDownLatch(1)
        showAlone()
        tapDownload()
        cover()
        finish()
        settle()
        app(Lifecycle.State.RESUMED)
        isOpened.countDown()
        assertOpenAndPaused()
    }

    @Test
    fun `the share sheet opened before the file was open keeps it paused`() {
        isOpened = CountDownLatch(1)
        showAlone()
        tapDownload()
        finish()
        settle()
        cover()
        isOpened.countDown()
        assertOpenAndPaused()
        app(Lifecycle.State.RESUMED)
        assertOpenAndPaused()
    }

    @Test
    fun `a screen turned off before the file was open, and then made again by the system, has it paused`() {
        isOpened = CountDownLatch(1)
        showAlone()
        tapDownload()
        finish()
        settle()
        app(Lifecycle.State.CREATED)
        makeAgain()
        app(Lifecycle.State.RESUMED)
        isOpened.countDown()
        assertOpenAndPaused()
    }

    @Test
    fun `a page swiped away in the moment its download ends waits to be played, also once back`() {
        showAlone()
        tapDownload()
        composeRule.mainClock.autoAdvance = false
        finish()
        settleUndrawn()
        isShown = false
        composeRule.mainClock.autoAdvance = true
        assertOpenAndPaused()
        turn(shown = true)
        assertOpenAndPaused()
    }

    @Test
    fun `a process that ended after the download did opens the file paused in the next one`() {
        showAlone()
        tapDownload()
        app(Lifecycle.State.CREATED)
        finish()
        settle()
        // The next one has to add the files to itself again.
        store.loadable = false
        store.told.clear()
        store.looked = 0
        makeAgain()
        app(Lifecycle.State.RESUMED)
        assertOpenAndPaused()
        assertEquals("the store is not asked", 0, store.looked)
        assertEquals(emptyList<String>(), store.told)
    }

    @Test
    fun `a download that ends after the app was away, or its screen made again, plays`() {
        showAlone()
        tapDownload()
        app(Lifecycle.State.CREATED)
        makeAgain()
        app(Lifecycle.State.RESUMED)
        await(R.string.browser_download_cancel)
        finish()
        assertTrue(plays())
    }
}
