package org.ntust.app.tigerduck.ui.screen.debug

import android.app.Application
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.files.DecoderInstaller
import org.ntust.app.tigerduck.files.DecoderModule
import org.ntust.app.tigerduck.files.FileViewer
import org.ntust.app.tigerduck.files.ViewerKind
import org.ntust.app.tigerduck.ui.screen.files.FakeDecoderInstaller
import org.ntust.app.tigerduck.ui.screen.files.FileViewerActivity
import org.ntust.app.tigerduck.util.forgetFileProviderRoots
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
// A plain Application: the real one is a Hilt app this test does not need.
@Config(application = Application::class)
class ViewerSamplesDebugScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val assets = File("src/debug/assets/viewer-samples")

    @Before
    fun freshFileProvider() = forgetFileProviderRoots()

    private val store = FakeDecoderInstaller()

    private fun show() {
        composeRule.setContent { MaterialTheme { ViewerSamplesDebugScreen(onBack = {}, installerOf = { store }) } }
        composeRule.waitForIdle()
    }

    private fun tap(name: String): Intent {
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(name))
        composeRule.onNodeWithText(name).performClick()
        composeRule.waitUntil(10_000) { shadowOf(composeRule.activity).peekNextStartedActivity() != null }
        return shadowOf(composeRule.activity).nextStartedActivity
    }

    private fun copied(name: String) = File(composeRule.activity.cacheDir, "viewer_samples/bundled/$name")

    @Test
    fun `the page lists the samples and offers a file on the phone`() {
        show()

        composeRule.onNodeWithText("Open a file on this phone").assertExists()
        composeRule.onNodeWithText("h264.mp4").assertExists()
    }

    @Test
    fun `a video sample opens in the viewer, as a Moodle file of its name and type would`() {
        show()

        val started = tap("hevc-main10-4k60.mov")

        assertEquals(FileViewerActivity::class.java.name, started.component?.className)
        assertEquals(ViewerKind.VIDEO.name, started.getStringExtra(FileViewer.EXTRA_KIND))
        assertEquals("hevc-main10-4k60.mov", started.getStringExtra(FileViewer.EXTRA_NAME))
        assertEquals("video/quicktime", started.type)
        assertTrue(started.data.toString(), started.data.toString().contains("viewer_samples"))
        assertArrayEquals(File(assets, "hevc-main10-4k60.mov").readBytes(), copied("hevc-main10-4k60.mov").readBytes())
    }

    @Test
    fun `a gzip sample opens under its own name, from the copy stored apart`() {
        show()

        val started = tap("archive.tar.gz")

        assertEquals(ViewerKind.ARCHIVE.name, started.getStringExtra(FileViewer.EXTRA_KIND))
        assertEquals("archive.tar.gz", started.getStringExtra(FileViewer.EXTRA_NAME))
        assertArrayEquals(File(assets, "archive.tar.gz.sample").readBytes(), copied("archive.tar.gz").readBytes())
    }

    @Test
    fun `the decoder's page opens in a state of its own to look at, and back from it is the list`() {
        show()

        fun row(name: String) {
            composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(name))
            composeRule.onNodeWithText(name).performClick()
            composeRule.waitForIdle()
        }
        fun back() = composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        fun text(id: Int) = composeRule.activity.getString(id)

        row(DecoderSample.ASKING.title)
        composeRule.onNodeWithText(text(R.string.file_viewer_decoder_download)).assertExists()
        back()
        row(DecoderSample.CHECKING.title)
        composeRule.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertExists()
        composeRule.onNodeWithText(text(R.string.browser_download_cancel)).assertDoesNotExist()
        back()
        row(DecoderSample.CONSENT.title)
        composeRule.onNodeWithText(text(R.string.browser_download_cancel)).assertExists()
        back()
        row(DecoderSample.DOWNLOADING.title)
        composeRule.onNodeWithText(text(R.string.browser_download_cancel)).assertExists()
        back()
        row(DecoderSample.PARTLY.title)
        composeRule.onNodeWithContentDescription(text(R.string.action_close)).performClick()
        composeRule.onNodeWithText(text(R.string.file_viewer_decoder_download)).assertDoesNotExist()
        back()
        row(DecoderSample.PARTLY_FAILED.title)
        composeRule.onNodeWithText(text(R.string.browser_download_failed)).assertExists()
        composeRule.onNodeWithContentDescription(text(R.string.action_close)).assertExists()
        back()
        row(DecoderSample.FAILED.title)
        composeRule.onNodeWithText(text(R.string.browser_download_failed)).assertExists()
        back()
        composeRule.onNodeWithText("Open a file on this phone").assertExists()
    }

    @Test
    fun `the live page asks and really tries, and is only there where there is a store`() {
        show()
        val list = composeRule.onNode(hasScrollToNodeAction())
        if (!DecoderModule.FROM_STORE) {
            assertTrue(runCatching { list.performScrollToNode(hasText(DecoderSample.LIVE.title)) }.isFailure)
            return
        }
        list.performScrollToNode(hasText(DecoderSample.LIVE.title))
        composeRule.onNodeWithText(DecoderSample.LIVE.title).performClick()
        composeRule.waitForIdle()

        fun text(id: Int) = composeRule.activity.getString(id)
        fun await(id: Int) = composeRule.waitUntil(5_000) { runCatching { composeRule.onNodeWithText(text(id)).assertExists() }.isSuccess }
        // There is no file to open in another app.
        fun assertNoOtherApp() = composeRule.onNodeWithText(text(R.string.file_viewer_open_elsewhere)).assertDoesNotExist()
        await(R.string.file_viewer_decoder_download)
        assertNoOtherApp()
        composeRule.onNodeWithText(text(R.string.file_viewer_decoder_download)).performClick()
        composeRule.waitUntil(5_000) { "install" in store.told }
        store.say(DecoderInstaller.Step.Failed)
        await(R.string.browser_download_failed)
        assertNoOtherApp()
    }

    @Test
    fun `a web page goes to the share sheet, as from Moodle`() {
        show()

        val started = tap("page.html")

        assertEquals(Intent.ACTION_CHOOSER, started.action)
        @Suppress("DEPRECATION")
        val inner = started.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND, inner.action)
    }
}
