package org.ntust.app.tigerduck.ui.screen.files

import android.app.Application
import android.media.AudioManager
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.annotation.OptIn
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import com.google.android.gms.tasks.Tasks
import com.google.android.play.core.splitinstall.SplitInstallManager
import com.google.android.play.core.splitinstall.SplitInstallSessionState
import com.google.android.play.core.splitinstall.SplitInstallStateUpdatedListener
import com.google.android.play.core.splitinstall.model.SplitInstallSessionStatus
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.files.DecoderModule
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The page, the real [DecoderModule] under it and what Google Play tells that, with the app left and come back to. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class FetchedFromPlayTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val audio = shadowOf(RuntimeEnvironment.getApplication().getSystemService(AudioManager::class.java))
    private val listeners = mutableListOf<SplitInstallStateUpdatedListener>()
    private var started = 0
    private val play = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SplitInstallManager::class.java)) { _, method, args ->
        when (method.name) {
            "registerListener" -> { listeners += args[0] as SplitInstallStateUpdatedListener; null }
            "getSessionStates" -> Tasks.forResult(emptyList<SplitInstallSessionState>())
            "startInstall" -> Tasks.forResult(7).also { started++ }
            else -> error(method.name)
        }
    } as SplitInstallManager
    private val module = DecoderModule(RuntimeEnvironment.getApplication()) { play }
    private var isThere = false

    private fun say(status: Int, bytes: Long) {
        val word = SplitInstallSessionState.create(7, status, 0, bytes, 20, listOf("decoder"), emptyList())
        composeRule.runOnUiThread { listeners.forEach { it.onStateUpdate(word) } }
        settle()
    }

    /** With what is done off the main thread, and with no frame needed: there is none while the app is away. */
    private fun settle() = repeat(20) {
        shadowOf(Looper.getMainLooper()).idle()
        composeRule.mainClock.scheduler.runCurrent()
        Thread.sleep(5)
    }

    private fun awaitText(id: Int) = composeRule.waitUntil(5_000) {
        runCatching { composeRule.onNodeWithText(composeRule.activity.getString(id)).assertIsDisplayed() }.isSuccess
    }

    private fun View.playerView(): PlayerView? = when (this) {
        is PlayerView -> this
        is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).playerView() }
        else -> null
    }

    private fun player(): Player? = composeRule.runOnUiThread { composeRule.activity.window.decorView.playerView()?.player }

    private fun download() {
        composeRule.setContent {
            FetchedMedia(
                "content://files/film.mov".toUri(), audio = false, isShown = true, remember { Resume(0, true) }, module, onOpenElsewhere = {},
                available = { isThere }, open = { _, _ -> SoftwarePlayerTest.FakeDecoder() },
            ) { throw AssertionError(it.toString()) }
        }
        awaitText(R.string.file_viewer_decoder_download)
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.file_viewer_decoder_download)).performClick()
        composeRule.waitUntil(5_000) { started == 1 }
        say(SplitInstallSessionStatus.DOWNLOADING, 5)
        awaitText(R.string.browser_download_cancel)
    }

    private fun finish() {
        isThere = true
        say(SplitInstallSessionStatus.INSTALLED, 20)
    }

    private fun playsOnceOpen(): Boolean {
        composeRule.waitUntil(5_000) { player() != null }
        composeRule.waitForIdle()
        return player()!!.let { composeRule.runOnUiThread { it.playWhenReady } }
    }

    @Test
    fun `installed while the app is away, the file is open and paused on the way back`() {
        download()
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        finish()
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        assertEquals(false, playsOnceOpen())
        assertNull(audio.lastAudioFocusRequest)
        assertEquals(1, started)
    }

    @Test
    fun `installed once the app is back, the file plays`() {
        download()
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        say(SplitInstallSessionStatus.DOWNLOADING, 9)
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        awaitText(R.string.browser_download_cancel)
        finish()
        assertEquals(true, playsOnceOpen())
        assertNotNull(audio.lastAudioFocusRequest)
    }
}
