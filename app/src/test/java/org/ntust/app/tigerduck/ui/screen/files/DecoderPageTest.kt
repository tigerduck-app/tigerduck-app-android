package org.ntust.app.tigerduck.ui.screen.files

import android.app.Application
import android.net.Uri
import android.text.format.Formatter
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertRangeInfoEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.files.DecoderInstaller.Step
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The page that fetches the file viewer's decoder, as it is read, tapped and heard. */
@RunWith(RobolectricTestRunner::class)
// A plain Application: the real one is a Hilt app these tests do not need.
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DecoderPageTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val tapped = mutableListOf<String>()
    private var state by mutableStateOf<DecoderState>(DecoderState.Asking(22_000_000))

    private fun text(id: Int, vararg args: Any) =
        if (args.isEmpty()) composeRule.activity.getString(id) else composeRule.activity.getString(id, *args)
    private fun size(bytes: Long) = Formatter.formatShortFileSize(composeRule.activity, bytes)
    private fun amount(of: String) = text(R.string.browser_download_progress).replace("%1\$@", of)
    private fun tap(id: Int) = composeRule.onNodeWithText(text(id)).performScrollTo().assertIsDisplayed().performClick()

    private val live = SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)
    private val quiet = SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion)

    private fun show(of: DecoderState, fontScale: Float = 1f) {
        state = of
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                MaterialTheme {
                    DecoderPage(state, onDownload = { tapped += "download" }, onCancel = { tapped += "cancel" }, onOpenElsewhere = { tapped += "elsewhere" })
                }
            }
        }
    }

    @Test
    fun `asking says why and how large, and offers the download and another app`() {
        show(DecoderState.Asking(22_000_000))

        composeRule.onNodeWithText(text(R.string.file_viewer_decoder_needed, size(22_000_000))).assertIsDisplayed().assert(live)
        tap(R.string.file_viewer_decoder_download)
        tap(R.string.file_viewer_open_elsewhere)
        assertEquals(listOf("download", "elsewhere"), tapped)
    }

    @Test
    fun `downloading has a bar that tells how far, and the amount is not read out at each change`() {
        show(DecoderState.Downloading())
        val bar = composeRule.onNodeWithContentDescription(text(R.string.browser_download_progress_label))
        bar.assertRangeInfoEquals(ProgressBarRangeInfo.Indeterminate)
        composeRule.onNodeWithText(amount(size(0))).assert(live)

        state = DecoderState.Downloading(5_500_000, 22_000_000)
        bar.assertRangeInfoEquals(ProgressBarRangeInfo(0.25f, 0f..1f))
        composeRule.onNodeWithText(amount("${size(5_500_000)} / ${size(22_000_000)}")).assertIsDisplayed().assert(quiet)
        tap(R.string.browser_download_cancel)
        assertEquals(listOf("cancel"), tapped)
    }

    @Test
    fun `a failure says so aloud, and offers another try and another app`() {
        show(DecoderState.Failed)

        composeRule.onNodeWithText(text(R.string.browser_download_failed)).assertIsDisplayed().assert(live)
        tap(R.string.action_retry)
        tap(R.string.file_viewer_open_elsewhere)
        assertEquals(listOf("download", "elsewhere"), tapped)
    }

    @Test
    @Config(qualifiers = "w640dp-h320dp-land")
    fun `everything can be reached on a short screen in the largest text`() {
        show(DecoderState.Asking(22_000_000), fontScale = 2f)
        tap(R.string.file_viewer_decoder_download)
        tap(R.string.file_viewer_open_elsewhere)

        state = DecoderState.Downloading(5_500_000, 22_000_000)
        composeRule.waitForIdle()
        tap(R.string.browser_download_cancel)

        state = DecoderState.Failed
        composeRule.waitForIdle()
        tap(R.string.action_retry)
        tap(R.string.file_viewer_open_elsewhere)
        assertEquals(listOf("download", "elsewhere", "cancel", "download", "elsewhere"), tapped)
    }

    @Test
    fun `a file that needs the decoder asks once, and plays as soon as it is there`() {
        val store = FakeDecoderInstaller()
        composeRule.setContent {
            MaterialTheme { NeedsDecoder(store, isShown = true, onOpenElsewhere = {}, available = { store.loadable }) { Text("playing") } }
        }
        fun waitFor(what: String) = composeRule.waitUntil(5_000) { runCatching { composeRule.onNodeWithText(what).assertExists() }.isSuccess }
        waitFor(text(R.string.file_viewer_decoder_download))
        composeRule.onNodeWithText("playing").assertDoesNotExist()

        tap(R.string.file_viewer_decoder_download)
        composeRule.waitForIdle()
        store.say(Step.NeedsConsent)
        composeRule.waitUntil(5_000) { "consent" in store.told }
        store.say(Step.Installed)

        waitFor("playing")
        assertEquals(listOf("install", "consent"), store.told)
    }

    private var isShown by mutableStateOf(true)

    private fun showPartly(store: FakeDecoderInstaller, available: () -> Boolean): () -> Int {
        var ready = 0
        composeRule.setContent {
            MaterialTheme {
                Text("playing")
                PartlyPlayed(Uri.parse("content://a/b.mkv"), store, isShown, available) { ready++ }
            }
        }
        composeRule.waitForIdle()
        return { ready }
    }

    private fun waitFor(what: () -> Unit) = composeRule.waitUntil(5_000) { runCatching(what).isSuccess }

    @Test
    fun `a file played in part plays on under a notice, and changes over once the decoder is there`() {
        val store = FakeDecoderInstaller()
        val ready = showPartly(store) { store.loadable }
        waitFor { composeRule.onNodeWithText(text(R.string.file_viewer_decoder_partly, size(22_000_000))).assertIsDisplayed().assert(live) }
        composeRule.onNodeWithText("playing").assertExists()

        tap(R.string.file_viewer_decoder_download)
        composeRule.waitForIdle()
        store.say(Step.Running(5_500_000, 22_000_000))
        waitFor { composeRule.onNodeWithContentDescription(text(R.string.browser_download_progress_label)).assertRangeInfoEquals(ProgressBarRangeInfo(0.25f, 0f..1f)) }
        assertEquals(0, ready())
        store.say(Step.Installed)
        composeRule.waitUntil(5_000) { ready() == 1 }
    }

    @Test
    fun `the notice closes for good, and the download begun goes on to its end`() {
        val store = FakeDecoderInstaller()
        val ready = showPartly(store) { store.loadable }
        waitFor { tap(R.string.file_viewer_decoder_download) }
        composeRule.onNodeWithContentDescription(text(R.string.action_close)).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(text(R.string.browser_download_cancel)).assertDoesNotExist()
        composeRule.onNodeWithText("playing").assertExists()
        assertEquals(listOf("install"), store.told)

        store.say(Step.Installed)
        composeRule.waitUntil(5_000) { ready() == 1 }
    }

    @Test
    fun `a file played in part asks the store only once it is the one shown`() {
        isShown = false
        val store = FakeDecoderInstaller()
        val ready = showPartly(store) { store.loadable }
        repeat(20) { composeRule.waitForIdle(); Thread.sleep(5) }
        assertEquals(0, store.looked)
        composeRule.onNodeWithText(text(R.string.file_viewer_decoder_download)).assertDoesNotExist()

        isShown = true
        waitFor { composeRule.onNodeWithText(text(R.string.file_viewer_decoder_download)).assertIsDisplayed() }
        assertEquals(1, store.looked)
        assertEquals(0, ready())
    }

    @Test
    fun `a file played in part changes over at once where the decoder is inside`() {
        val store = FakeDecoderInstaller()
        val ready = showPartly(store) { true }
        composeRule.waitUntil(5_000) { ready() == 1 }
        assertEquals(emptyList<String>(), store.told)
    }

    @Test
    @Config(qualifiers = "w640dp-h320dp-land")
    fun `the notice can be used on a short screen in the largest text`() {
        var notice by mutableStateOf<DecoderState>(DecoderState.Asking(22_000_000))
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                MaterialTheme { DecoderNotice(notice, { tapped += "download" }, { tapped += "cancel" }, { tapped += "close" }) }
            }
        }
        tap(R.string.file_viewer_decoder_download)
        notice = DecoderState.Downloading(5_500_000, 22_000_000)
        composeRule.waitForIdle()
        tap(R.string.browser_download_cancel)
        notice = DecoderState.Failed
        composeRule.waitForIdle()
        tap(R.string.action_retry)
        composeRule.onNodeWithContentDescription(text(R.string.action_close)).performScrollTo().performClick()
        assertEquals(listOf("download", "cancel", "download", "close"), tapped)
    }

    @Test
    fun `a file plays without a question where the decoder is inside`() {
        val store = FakeDecoderInstaller()
        composeRule.setContent { MaterialTheme { NeedsDecoder(store, isShown = true, onOpenElsewhere = {}, available = { true }) { Text("playing") } } }
        composeRule.waitUntil(5_000) { runCatching { composeRule.onNodeWithText("playing").assertExists() }.isSuccess }
        assertEquals(emptyList<String>(), store.told)
    }
}
